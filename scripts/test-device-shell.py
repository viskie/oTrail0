#!/usr/bin/env python3
"""Linux host integration checks; these do not validate Android policy or a phone GPU."""
import os
import pathlib
import select
import signal
import socket
import subprocess
import tempfile
import threading
import time
import uuid

ROOT = pathlib.Path(__file__).resolve().parents[1]
NATIVE = ROOT / "app/src/main/device-shell"


def until(process, marker):
    data = b""
    deadline = time.monotonic() + 5
    while marker not in data:
        remaining = deadline - time.monotonic()
        assert remaining > 0 and select.select([process.stdout], [], [], remaining)[0], data
        chunk = os.read(process.stdout.fileno(), 4096)
        assert chunk, data
        data += chunk
    return data


def pty_test(tmp):
    binary = tmp / "pty"
    subprocess.run(["cc", "-Wall", "-Werror", '-DOTRAIL_SHELL="/bin/sh"', NATIVE / "pty.c",
                    "-lutil", "-o", binary], check=True)
    tty_file = tmp / "tty"
    env = dict(os.environ, PS1="READY> ", ENV="/dev/null")
    with subprocess.Popen([binary, tty_file, "24", "80"], env=env,
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE) as proc:
        until(proc, b"READY> ")
        tty = tty_file.read_text().strip()
        assert tty.startswith("/dev/pts/")
        subprocess.run(["stty", "-F", tty, "rows", "31", "cols", "98"], check=True)
        proc.stdin.write(b"stty size\n"); proc.stdin.flush()
        assert b"31 98" in until(proc, b"READY> ")
        proc.stdin.write(b"sleep 20\n"); proc.stdin.flush()
        until(proc, b"sleep 20"); time.sleep(.1)
        proc.stdin.write(b"\x03"); proc.stdin.flush(); until(proc, b"READY> ")
        proc.stdin.write(b"exit 37\n"); proc.stdin.flush()
        assert proc.wait(timeout=3) == 37
    assert not tty_file.exists()
    with subprocess.Popen([binary, tty_file, "24", "80"], env=env, stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE) as proc:
        until(proc, b"READY> ")
        proc.stdin.write(b"echo $$ > shell.pid\n"); proc.stdin.flush(); until(proc, b"READY> ")
        pid = int(pathlib.Path("shell.pid").read_text())
        proc.terminate(); proc.wait(timeout=3)
        assert not pathlib.Path(f"/proc/{pid}").exists()
    print("PASS controlling PTY, resize, foreground interrupt, exit status, child cleanup")


def broker_test(tmp):
    binary = tmp / "client"
    subprocess.run(["cc", "-Wall", "-Werror", NATIVE/"client.c", "-o",binary],check=True)
    name="otrail-test."+uuid.uuid4().hex
    with socket.socket(socket.AF_UNIX) as server:
        server.bind("\0"+name); server.listen()
        def reply():
            with server.accept()[0] as peer:
                assert peer.makefile("rb").readline()==b"run vector-add 64\n"
                peer.sendall(b"\x45unsupported GPU\n")
        worker=threading.Thread(target=reply);worker.start()
        result=subprocess.run([binary,"run","vector-add","64"],env=dict(os.environ,OTRAIL_GPU_SOCKET=name),capture_output=True)
        worker.join(timeout=2)
        assert result.returncode==69 and result.stderr==b"unsupported GPU\n"
    print("PASS abstract socket client protocol, UID check, output and nonzero status propagation")


def help_test(tmp):
    tools=tmp/"path space";tools.mkdir()
    fake=tools/"unknown-tool";fake.write_text("#!/bin/sh\ntouch "+str(tmp/"executed"));fake.chmod(0o700)
    env=dict(os.environ,PATH=f"{tools}:/usr/bin",OTRAIL_COMMANDS=str(ROOT/"modules/mod15/assets"),OTRAIL_BACKEND="deb")
    def run(query):
        return subprocess.run(["/bin/bash","-c",'. "$OTRAIL_COMMANDS/rc"; help "$@"',"help",*query],env=env,capture_output=True,text=True)
    inventory=run(["--all","--no-color"])
    assert inventory.returncode==0 and "\x1b" not in inventory.stdout
    assert str(fake) in inventory.stdout and "Other" in inventory.stdout and not (tmp/"executed").exists()
    assert "builtin" in run(["printf"]).stdout and "/usr/bin/printf" in run(["printf"]).stdout
    assert "vector-add" not in run(["--search","no-such-command-987"]).stdout
    assert run(["no-such-command-987"]).returncode==1 and "Vulkan compute" in run(["--search","Vulkan"]).stdout
    print("PASS inventory, paths with spaces, multiple origins, unknown binaries, lookup/search/no-color")


def capsule_test(tmp):
    folder=tmp/"caps";folder.mkdir();os.mkfifo(folder/"in")
    cmd='. "$STARTUP"; echo ready; read -r stop'
    env=dict(os.environ,STARTUP=str(ROOT/"modules/mod3/assets/capsule.rc"),OTRAIL_CAPSULE=str(folder),
             SHELL="/bin/bash",OTRAIL_TIMEOUT="/usr/bin/timeout",OTRAIL_COMMANDS="")
    with subprocess.Popen(["/bin/bash","-c",cmd],env=env,stdin=subprocess.PIPE,stdout=subprocess.PIPE) as proc:
        until(proc,b"ready")
        (folder/"script").write_text("printf 'alpha\\nbeta\\n' | grep beta; exit 23\n")
        with (folder/"in").open("w") as writer: writer.write("run\n")
        for _ in range(100):
            if (folder/"exit").exists():break
            time.sleep(.03)
        assert (folder/"output").read_text()=="beta\n" and (folder/"exit").read_text()=="23\n"
        with (folder/"in").open("w") as writer: writer.write("stop\n")
        proc.stdin.write(b"done\n");proc.stdin.flush();proc.wait(timeout=2)
    print("PASS private per-session capsule, Bash pipeline, exit status, independent PTY input")


with tempfile.TemporaryDirectory() as name:
    tmp=pathlib.Path(name)
    os.chdir(tmp)
    pty_test(tmp);broker_test(tmp);help_test(tmp);capsule_test(tmp)
