"""An agent that asks a new question after each 1 or 2, or for each line added to /tmp/quiz.cmd. Log: /tmp/quiz.log"""
import sys,os,tty,time,threading
log=open("/tmp/quiz.log","w",buffering=1); tty.setraw(0); q=[0]; same=len(sys.argv)>1; L=threading.Lock()
def st(s): os.write(1,f"\x1b]7501;state={s}:app=claude\x07".encode())
def ask():
    with L:
        q[0]+=1; st("working"); n=1 if same else q[0]
        os.write(1,("\x1b[2J\x1b[H"+"\r\n".join(["─"*60," Bash command",f"   touch file{n}"," Do you want to proceed?"," ❯ 1. Yes","   2. No",""," Esc to cancel"])).encode()); st("blocked"); log.write("%.3f ASK %d\n"%(time.time(),q[0]))
ask()
def cmds():
    pos=0; open("/tmp/quiz.cmd","w").close()
    while True:
        time.sleep(.005); d=open("/tmp/quiz.cmd").read()
        for _ in d[pos:].splitlines(): ask()
        pos=len(d)
threading.Thread(target=cmds,daemon=True).start()
while True:
    b=os.read(0,1024); log.write("%.3f GOT %r during question %d\n"%(time.time(),b,q[0]))
    if b in (b"1",b"2"): ask()
