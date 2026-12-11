#ifndef OTRAIL_SHELL
#define OTRAIL_SHELL "/system/bin/sh"
#endif
// API 1: bridge Java Process pipes to a controlling PTY; never parse shell input.
#define _GNU_SOURCE
#include <pty.h>
#include <unistd.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <errno.h>
#include <dirent.h>
#include <string.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/wait.h>
#include <sys/prctl.h>
#include <sys/stat.h>
static volatile sig_atomic_t stopped;
static void stop(int sig){stopped=sig;}
static int copy(int from,int to){
    char buf[4096]; ssize_t n=read(from,buf,sizeof buf);
    if(n<=0)return n<0 && errno==EINTR;
    for(ssize_t off=0;off<n;){
        ssize_t k=write(to,buf+off,n-off);
        if(k<0 && errno==EINTR && !stopped)continue;
        if(k<=0)return 0;
        off+=k;
    }
    return 1;
}
// Jobs with their own foreground/background group still belong to this PTY session.
static void signal_jobs(pid_t session,int sig){
    DIR *proc=opendir("/proc");if(!proc)return;
    struct dirent *ent;
    while((ent=readdir(proc))){
        char *end;long pid=strtol(ent->d_name,&end,10);
        if(*end || pid<=0 || pid==session)continue;
        char path[64],line[512];snprintf(path,sizeof path,"/proc/%ld/stat",pid);
        FILE *fp=fopen(path,"r");if(!fp)continue;
        if(fgets(line,sizeof line,fp)){
            char *fields=strrchr(line,')');long sid;
            if(fields && sscanf(fields+1," %*c %*d %*d %ld",&sid)==1 && sid==session)kill((pid_t)pid,sig);
        }
        fclose(fp);
    }
    closedir(proc);
}
int main(int argc,char **argv){
    if(argc!=4)return 64;
    struct winsize size={.ws_row=atoi(argv[2]),.ws_col=atoi(argv[3])};
    int master; char name[128];
    struct sigaction sa={.sa_handler=stop};
    sigaction(SIGTERM,&sa,NULL);sigaction(SIGHUP,&sa,NULL);
    pid_t parent=getppid();
    prctl(PR_SET_PDEATHSIG,SIGTERM);
    if(getppid()!=parent)return 1;
    pid_t child=forkpty(&master,name,NULL,&size);
    if(child<0){perror("forkpty");return 1;}
    if(!child){
        execl(OTRAIL_SHELL,"sh","-i",(char*)NULL);
        perror("exec /system/bin/sh");_exit(127);
    }
    int fd=open(argv[1],O_CREAT|O_EXCL|O_NOFOLLOW|O_WRONLY,0600);
    if(fd<0){perror("PTY metadata");stopped=1;}
    else{dprintf(fd,"%s\n",name);close(fd);}
    struct pollfd p[]={{master,POLLIN,0},{STDIN_FILENO,POLLIN,0}};
    while(!stopped){
        int ready=poll(p,2,200);
        if(ready<0){if(errno==EINTR)continue;break;}
        if(!ready){
            siginfo_t info={0};
            if(waitid(P_PID,child,&info,WEXITED|WNOHANG|WNOWAIT)==0 && info.si_pid==child)break;
            continue;
        }
        if(p[0].revents && !copy(master,STDOUT_FILENO))break;
        if(p[1].revents && !copy(STDIN_FILENO,master))break;
    }
    pid_t fg=tcgetpgrp(master);
    if(fg>0 && fg!=getpgrp())kill(-fg,SIGHUP);
    close(master);signal_jobs(child,SIGHUP);kill(-child,SIGHUP);
    signal_jobs(child,SIGKILL);
    int status=0;
    for(int i=0;i<25;i++){
        pid_t done=waitpid(child,&status,WNOHANG);
        if(done==child)goto finished;
        usleep(20000);
    }
    kill(-child,SIGKILL);
    while(waitpid(child,&status,0)<0 && errno==EINTR){}
finished:
    unlink(argv[1]);
    return WIFEXITED(status)?WEXITSTATUS(status):128+WTERMSIG(status);
}
