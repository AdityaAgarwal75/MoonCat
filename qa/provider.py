from http.server import ThreadingHTTPServer,BaseHTTPRequestHandler
from pathlib import Path
import hashlib,json,os,struct,threading,time,urllib.parse
import libtorrent as lt
ROOT=Path(os.environ.get("MOONCAT_QA_ROOT","qa-fixtures"))
PACK=ROOT/"MooncatPlaybackPack"
fs=lt.file_storage();lt.add_files(fs,str(PACK))
t=lt.create_torrent(fs,16384,lt.create_torrent.v1_only)
t.add_tracker("http://10.0.2.2:8900/announce");t.set_priv(False)
lt.set_piece_hashes(t,str(ROOT))
torrent=lt.bencode(t.generate());(ROOT/"MooncatPlaybackPack.torrent").write_bytes(torrent)
ti=lt.torrent_info(torrent);HASH=str(ti.info_hash())
session=lt.session({"listen_interfaces":"0.0.0.0:6881","enable_dht":False,"enable_lsd":False,"enable_upnp":False,"enable_natpmp":False,"upload_rate_limit":1500000})
handle=session.add_torrent({"ti":ti,"save_path":str(ROOT),"flags":lt.torrent_flags.seed_mode})
STATE={"mode":"torrent","hash":HASH,"files":[ti.files().file_path(i) for i in range(ti.num_files())]}
(ROOT/"fixture-state.json").write_text(json.dumps(STATE,indent=2))
LOG=ROOT/"requests.jsonl"
class Handler(BaseHTTPRequestHandler):
 protocol_version="HTTP/1.1"
 def log_message(self,*args):pass
 def send_bytes(self,data,typ="application/json",code=200,headers=None,head=False):
  self.send_response(code);self.send_header("Content-Type",typ);self.send_header("Content-Length",str(len(data)));self.send_header("Connection","close")
  for k,v in (headers or {}).items():self.send_header(k,v)
  self.end_headers()
  if not head:
   try:self.wfile.write(data)
   except (BrokenPipeError,ConnectionResetError):pass
 def json(self,obj):self.send_bytes(json.dumps(obj).encode())
 def do_HEAD(self):self.route(True)
 def do_GET(self):self.route(False)
 def route(self,head):
  path=urllib.parse.unquote(urllib.parse.urlsplit(self.path).path)
  with LOG.open("a") as f:f.write(json.dumps({"time":time.time(),"port":self.server.server_port,"path":path,"range":self.headers.get("Range")})+"\n")
  port=self.server.server_port;fast=port==8901;base="http://127.0.0.1:"+str(port)
  if path=="/control":
   q=urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query);STATE["mode"]=q.get("mode",[STATE["mode"]])[0];return self.json(STATE)
  if path=="/state.json":
   st=handle.status();return self.json({**STATE,"seeding":st.is_seeding,"peers":st.num_peers,"uploaded":st.total_payload_upload})
  if path=="/announce":
   raw=self.path.split("info_hash=",1)[-1].split("&",1)[0];h=urllib.parse.unquote_to_bytes(raw.replace("+"," "))
   peers=bytes([10,0,2,2])+struct.pack("!H",6881) if h.hex()==HASH else b""
   return self.send_bytes(lt.bencode({b"interval":10,b"complete":1 if peers else 0,b"incomplete":0,b"peers":peers}),"application/x-bittorrent")
  if path=="/manifest.json":
   return self.json({"id":"mooncat.qa."+str(port),"name":"QA Fast" if fast else "QA Slow","version":"1.0.0","description":"Isolated Mooncat playback test fixtures","types":["series"],"resources":[{"name":n,"types":["series"],"idPrefixes":["tt900000001"]} for n in ["meta","stream","subtitles"]]+["catalog"],"catalogs":[{"type":"series","id":"mooncat-qa","name":"Mooncat QA"}]})
  meta={"id":"tt900000001","type":"series","name":"Mooncat QA Playback","poster":base+"/poster.jpg","background":base+"/poster.jpg","description":"Controlled 150-second episodes for navigation, source fallback, audio, subtitles, and next episode checks.","genres":["Testing"],"released":"2020-01-01T00:00:00.000Z","videos":[{"id":"tt900000001:"+str(season)+":"+str(i),"title":"QA S"+str(season)+" Episode "+str(i),"season":season,"episode":i,"released":"2020-01-01T00:00:00.000Z","available":True} for season in range(1,9) for i in [1,2]]}
  if path.startswith("/catalog/"):return self.json({"metas":[meta]})
  if path.startswith("/meta/"):return self.json({"meta":meta})
  episode=2 if path.rsplit(":",1)[-1].startswith("2") else 1;filename="Episode%02d.mp4"%episode
  if path.startswith("/subtitles/") and path.endswith(".json"):return self.json({"subtitles":[{"id":"qa-en","lang":"eng","url":base+"/subtitles/Episode%02d.srt"%episode}]})
  if path.startswith("/stream/"):
   size=(PACK/filename).stat().st_size;hint={"filename":filename,"bingeGroup":"qa-release","videoSize":size}
   if STATE["mode"]=="http":
    streams=[{"name":"QA Hindi 1080p","title":"Fast HTTP" if fast else "Slow HTTP","url":base+("/media/" if fast else "/slow/")+filename,"behaviorHints":hint}]
   elif fast:
    streams=[{"name":"QA Hindi 1080p","title":"Verified fixture torrent | seeds: 20","infoHash":HASH,"fileIdx":STATE["files"].index("MooncatPlaybackPack/"+filename),"sources":["tracker:http://10.0.2.2:8900/announce"],"behaviorHints":hint}]
   else:
    streams=[{"name":"QA Hindi 1080p","title":"Unreachable torrent "+str(i)+" | seeds: 9999","infoHash":hashlib.sha1(("mooncat-dead-"+str(i)).encode()).hexdigest(),"fileIdx":STATE["files"].index("MooncatPlaybackPack/"+filename),"sources":["tracker:http://10.0.2.2:8900/announce"],"behaviorHints":hint} for i in range(12)]
   return self.json({"streams":streams})
  if path.startswith("/slow/"):time.sleep(12)
  if path.startswith(("/media/","/slow/")):
   p=PACK/path.rsplit("/",1)[-1]
   if not p.is_file():return self.send_bytes(b"missing","text/plain",404)
   data=p.read_bytes();start=0;end=len(data)-1;code=200;headers={"Accept-Ranges":"bytes"}
   r=self.headers.get("Range","")
   if r.startswith("bytes="):
    try:
     a,b=r[6:].split("-",1);start=int(a or 0);end=min(int(b) if b else end,end)
     if start> end:return self.send_bytes(b"","text/plain",416,{"Content-Range":"bytes */"+str(len(data))})
     code=206;headers["Content-Range"]="bytes "+str(start)+"-"+str(end)+"/"+str(len(data))
    except ValueError:pass
   return self.send_bytes(data[start:end+1],"video/mp4",code,headers,head)
  if path.startswith("/subtitles/") and path.endswith(".srt"):return self.send_bytes((ROOT/path.rsplit("/",1)[-1]).read_bytes(),"application/x-subrip")
  if path=="/poster.jpg":return self.send_bytes((ROOT/"poster.jpg").read_bytes(),"image/jpeg",head=head)
  return self.send_bytes(b"missing","text/plain",404)
for port in [8900,8901]:
 threading.Thread(target=ThreadingHTTPServer(("127.0.0.1",port),Handler).serve_forever,daemon=True).start()
print(json.dumps(STATE),flush=True)
while True:time.sleep(2)

