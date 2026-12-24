"""An agent that turns idle, working or blocked for each such line added to /tmp/flip.cmd. Log: /tmp/flip.log"""
import os,tty,time,threading
log=open("/tmp/flip.log","w",buffering=1); tty.setraw(0); s=["idle",0]
def st(x): s[0]=x; os.write(1,f"\x1b]7501;state={x}:app=claude\x07".encode())
def show(x):
    os.write(1,("\x1b[2J\x1b[H"+("Overwrite it? (y/n) " if x=="blocked" else "ready\r\n> ")).encode()); st(x); s[1]=time.time(); log.write("%.3f STATE %s\n"%(s[1],x))
show("working"); show("idle"); open("/tmp/flip.cmd","w").close()
def cmds():
    pos=0
    while True:
        time.sleep(.003); d=open("/tmp/flip.cmd").read()
        for l in d[pos:].splitlines(): show(l.strip())
        pos=len(d)
threading.Thread(target=cmds,daemon=True).start()
while True: b=os.read(0,99); log.write("%.3f GOT %r in %s %.0f ms\n"%(time.time(),b,s[0],(time.time()-s[1])*1000))
