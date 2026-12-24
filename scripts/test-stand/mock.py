import json,sys
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
Q={"questions":[{"question":"Which database should the service use?","header":"Database","multiSelect":False,"options":[{"label":"PostgreSQL","description":"Relational, strong consistency"},{"label":"SQLite","description":"Embedded, zero configuration"},{"label":"Redis","description":"In-memory key value store"}]}]}
class H(BaseHTTPRequestHandler):
    protocol_version="HTTP/1.1"
    def log_message(self,*a): pass
    def do_GET(self): self.j({"data":[]})
    def do_HEAD(self): self.j({})
    def j(self,o):
        b=json.dumps(o).encode(); self.send_response(200); self.send_header("content-type","application/json"); self.send_header("content-length",str(len(b))); self.end_headers()
        if self.command!="HEAD": self.wfile.write(b)
    def do_POST(self):
        r=json.loads(self.rfile.read(int(self.headers.get("content-length",0))) or b"{}")
        if "count_tokens" in self.path: return self.j({"input_tokens":10})
        if "/messages" not in self.path: return self.j({})
        names=[t.get("name") for t in r.get("tools",[])]
        msgs=r.get("messages",[]); texts=""; res=False
        for m0 in reversed(msgs):
            c=m0.get("content"); bl=c if isinstance(c,list) else [{"type":"text","text":c or ""}]
            i=max([k for k,b in enumerate(bl) if b.get("type")=="tool_result"],default=-1)
            t0=" ".join(b.get("text","") for b in bl[i+1:] if b.get("type")=="text")
            if i>=0 and "GOASK" not in t0 and "GOBASH" not in t0: res=True; break
            t=" ".join(b.get("text","") for b in bl if b.get("type")=="text")
            if "GOASK" in t or "GOBASH" in t: texts=t; break
            if m0.get("role")=="assistant": break
        print(self.path,r.get("model"),r.get("stream"),len(names),res,repr(texts[-60:]),flush=True)
        try: Q=json.load(open("/tmp/q.json"))
        except Exception: Q=globals()["Q"]
        block={"type":"text","text":"All done."}; stop="end_turn"
        if names and not res:
            if texts.rfind("GOBASH")>texts.rfind("GOASK"): block={"type":"tool_use","id":"toolu_%d"%len(msgs),"name":"Bash","input":json.load(open("/tmp/cmd.json"))}; stop="tool_use"
            elif "GOASK" in texts: block={"type":"tool_use","id":"toolu_%d"%len(msgs),"name":"AskUserQuestion","input":Q}; stop="tool_use"
        try: T=json.load(open("/tmp/tools.json"))
        except Exception: T=None
        if names and isinstance(T,dict) and T["run"] in json.dumps(msgs):
            k=len({b["id"] for m0 in msgs if isinstance(m0.get("content"),list) for b in m0["content"] if b.get("type")=="tool_use" and b.get("id","").startswith("toolu_"+T["run"]+"_")})
            last=[b.get("text","") for b in (msgs[-1]["content"] if isinstance(msgs[-1].get("content"),list) else [{"type":"text","text":msgs[-1].get("content")}]) if b.get("type")=="text"]
            open("/tmp/asked.log","a").write(json.dumps({"run":T["run"],"k":k,"last":[x[-200:] for x in last if "system-reminder" not in x]})+"\n")
            if k<len(T["seq"]): block={"type":"tool_use","id":"toolu_%s_%d"%(T["run"],k),"name":T["seq"][k][0],"input":T["seq"][k][1]}; stop="tool_use"
            else: block={"type":"text","text":"All done."}; stop="end_turn"
        m={"id":"msg_1","type":"message","role":"assistant","model":r.get("model"),"content":[],"stop_reason":None,"stop_sequence":None,"usage":{"input_tokens":10,"output_tokens":5}}
        if not r.get("stream"):
            m["content"]=[block]; m["stop_reason"]=stop; return self.j(m)
        ev=[("message_start",{"message":m})]
        if block["type"]=="text": ev+=[("content_block_start",{"index":0,"content_block":{"type":"text","text":""}}),("content_block_delta",{"index":0,"delta":{"type":"text_delta","text":block["text"]}})]
        else: ev+=[("content_block_start",{"index":0,"content_block":{**block,"input":{}}}),("content_block_delta",{"index":0,"delta":{"type":"input_json_delta","partial_json":json.dumps(block["input"])}})]
        if "GOTWO" in texts and block["type"]=="tool_use":
            two=dict(block,id=block["id"]+"b"); c=json.load(open("/tmp/cmd.json")); c["command"]=c["command"].replace("ls -la","ls -l")
            ev+=[("content_block_stop",{"index":0}),("content_block_start",{"index":1,"content_block":{**two,"input":{}}}),("content_block_delta",{"index":1,"delta":{"type":"input_json_delta","partial_json":json.dumps(c)}}),("content_block_stop",{"index":1})]
        else: ev+=[("content_block_stop",{"index":0})]
        ev+=[("message_delta",{"delta":{"stop_reason":stop,"stop_sequence":None},"usage":{"output_tokens":5}}),("message_stop",{})]
        b="".join("event: %s\ndata: %s\n\n"%(n,json.dumps({"type":n,**d})) for n,d in ev).encode()
        self.send_response(200); self.send_header("content-type","text/event-stream"); self.send_header("content-length",str(len(b))); self.end_headers(); self.wfile.write(b)
ThreadingHTTPServer(("127.0.0.1",8099),H).serve_forever()
