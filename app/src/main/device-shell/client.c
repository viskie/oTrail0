// A static ARM64 client runs under either libc environment, including PRoot.
#define _GNU_SOURCE
#include <sys/socket.h>
#include <sys/un.h>
#include <stddef.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
int main(int argc,char**argv){
    const char *name=getenv("OTRAIL_GPU_SOCKET");
    struct sockaddr_un addr={.sun_family=AF_UNIX};
    if(!name || strlen(name)>=sizeof(addr.sun_path)-1 || argc>5){fputs("Device Shell GPU interface unavailable or invalid arguments\n",stderr);return 64;}
    strcpy(addr.sun_path+1,name);
    int fd=socket(AF_UNIX,SOCK_STREAM,0);
    if(fd<0 || connect(fd,(void*)&addr,offsetof(struct sockaddr_un,sun_path)+1+strlen(name))){perror("Device Shell GPU connection");return 69;}
    struct ucred peer;socklen_t len=sizeof(peer);
    unsigned actual=(unsigned)-1; char line[160]; FILE *proc=fopen("/proc/self/status","r");
    if(proc){while(fgets(line,sizeof line,proc))if(sscanf(line,"Uid: %u",&actual)==1)break;fclose(proc);}
    if(getsockopt(fd,SOL_SOCKET,SO_PEERCRED,&peer,&len) || peer.uid!=actual){fputs("GPU peer UID mismatch\n",stderr);return 77;}
    FILE *out=fdopen(dup(fd),"w");
    if(!out)return 74;
    for(int i=1;i<argc;i++){
        if(strlen(argv[i])>40 || strspn(argv[i],"abcdefghijklmnopqrstuvwxyz0123456789-_")!=strlen(argv[i]))return 64;
        fprintf(out,"%s%s",i>1?" ":"",argv[i]);
    }
    fputc('\n',out);fclose(out);shutdown(fd,SHUT_WR);
    unsigned char code; if(read(fd,&code,1)!=1)return 74;
    char buf[1024];ssize_t n;
    while((n=read(fd,buf,sizeof buf))>0)fwrite(buf,1,n,code?stderr:stdout);
    return n<0?74:code;
}
