import argparse,datetime,json,pathlib,re,shlex,subprocess,time,xml.etree.ElementTree as ET
ROOT=pathlib.Path("qa-results");ROOT.mkdir(exist_ok=True)
ADB="adb";PKG="dev.mooncat.tv.v2.preview"
def adb(*args,check=True,timeout=35):
 return subprocess.run([ADB,"-s","emulator-5554",*args],check=check,capture_output=True,timeout=timeout).stdout
_device=None
def dump():
 global _device
 if _device is None:
  import uiautomator2 as u2
  _device=u2.connect("emulator-5554")
  _device.jsonrpc.setConfigurator({"waitForIdleTimeout":0,"waitForSelectorTimeout":0})
 raw=_device.dump_hierarchy(compressed=False)
 tree=ET.fromstring(raw)
 nodes=list(tree.iter("node"))
 if not nodes:raise RuntimeError("Fresh UI hierarchy was empty")
 parents={c:p for p in tree.iter() for c in p}
 return raw,nodes,parents
def bounds(n):
 v=list(map(int,re.findall(r"\d+",n.attrib.get("bounds",""))));return v if len(v)==4 else [0,0,0,0]
def center(b):return ((b[0]+b[2])/2,(b[1]+b[3])/2)
def describe(n):return {k:n.attrib.get(k,"") for k in ["text","content-desc","class","bounds","clickable","focusable","focused","checked","selected","enabled","scrollable"]}
def log(item):
 with (ROOT/"events.jsonl").open("a") as f:f.write(json.dumps({"at":datetime.datetime.now(datetime.timezone.utc).isoformat(),**item})+"\n")
def target(label,ns,parents):
 matches=[]
 for n in ns:
  if label.casefold() not in [n.attrib.get("text","").casefold(),n.attrib.get("content-desc","").casefold()]:continue
  if n.attrib.get("enabled","true")!="true":continue
  while n.attrib.get("clickable")!="true" and n in parents:n=parents[n]
  b=bounds(n)
  if n.attrib.get("clickable")=="true" and b[2]>b[0] and b[3]>b[1]:matches.append(n)
 unique={tuple(bounds(n)):n for n in matches}
 if len(unique)!=1:raise RuntimeError("Ambiguous or unavailable control "+label+": "+json.dumps([describe(n) for n in unique.values()]))
 return next(iter(unique.values()))
def state():
 raw,ns,_=dump()
 return {"focused":[describe(n) for n in ns if n.attrib.get("focused")=="true"],"labels":[n.attrib.get("text") or n.attrib.get("content-desc") for n in ns if n.attrib.get("text") or n.attrib.get("content-desc")],"controls":[describe(n) for n in ns if n.attrib.get("clickable")=="true" or n.attrib.get("scrollable")=="true"]}
def capture(name):
 name=re.sub("[^a-z0-9-]+","-",name.lower()).strip("-")
 raw,ns,_=dump();time.sleep(.2)
 (ROOT/(name+".xml")).write_text(raw)
 (ROOT/(name+".png")).write_bytes(adb("exec-out","screencap","-p"))
 if name in {"fixture-details", "player-pause-resume", "audio-tracks-dialog", "subtitles-dialog"}:
  import base64, io
  from PIL import Image
  preview=Image.open(ROOT/(name+".png")).convert("RGB")
  preview.thumbnail((640,360))
  buffer=io.BytesIO()
  preview.save(buffer,format="JPEG",quality=72)
  print("TV_PREVIEW",name,base64.b64encode(buffer.getvalue()).decode("ascii"))
 info={"name":name,"pid":adb("shell","pidof",PKG,check=False).decode().strip(),"focused":[describe(n) for n in ns if n.attrib.get("focused")=="true"],"labels":[n.attrib.get("text") or n.attrib.get("content-desc") for n in ns if n.attrib.get("text") or n.attrib.get("content-desc")],"controls":[describe(n) for n in ns if n.attrib.get("clickable")=="true" or n.attrib.get("scrollable")=="true"]}
 (ROOT/(name+".json")).write_text(json.dumps(info,indent=2));log({"capture":name,"pid":info["pid"]});return info
def key(k):
 raw,ns,_=dump();log({"action":"key","key":k,"focus":[describe(n) for n in ns if n.attrib.get("focused")=="true"]});adb("shell","input","keyevent",k);time.sleep(1)
def click(label,tap=False):
 visited={}
 for step in range(20):
  raw,ns,parents=dump();n=target(label,ns,parents);b=bounds(n);cx,cy=center(b)
  if tap:
   log({"action":"tap","target":describe(n)});adb("shell","input","tap",str(int(cx)),str(int(cy)));time.sleep(2);return
  focused=[v for v in ns if v.attrib.get("focused")=="true"]
  f=min(focused,key=lambda q:(bounds(q)[2]-bounds(q)[0])*(bounds(q)[3]-bounds(q)[1])) if focused else None
  if f is not None:
   fb=bounds(f);fx,fy=center(fb)
   if b[0]<=fx<=b[2] and b[1]<=fy<=b[3] and fb[0]<=cx<=fb[2] and fb[1]<=cy<=fb[3]:
    log({"action":"remote-click","target":describe(n),"focus":describe(f)});adb("shell","input","keyevent","KEYCODE_DPAD_CENTER");time.sleep(2);return
   dx,dy=cx-fx,cy-fy
   k=("KEYCODE_DPAD_RIGHT" if dx>0 else "KEYCODE_DPAD_LEFT") if abs(dx)>abs(dy) else ("KEYCODE_DPAD_DOWN" if dy>0 else "KEYCODE_DPAD_UP")
   mark=(tuple(fb),k)
   visited[mark]=visited.get(mark,0)+1
   if visited[mark]>3:raise RuntimeError("Remote focus navigation stalled at "+json.dumps(describe(f))+" heading to "+label)
  else:k="KEYCODE_DPAD_LEFT"
  log({"action":"focus-move","key":k,"toward":label,"target":describe(n),"focus":describe(f) if f is not None else None});adb("shell","input","keyevent",k);time.sleep(.6)
 raise RuntimeError("Could not focus "+label)

import traceback,urllib.request
results=[]
def test(name,fn):
 try:
  detail=fn()
  results.append({"name":name,"status":"PASS","detail":detail})
 except Exception as e:
  results.append({"name":name,"status":"FAIL","error":str(e),"trace":traceback.format_exc()})
 try:capture(name)
 except Exception as e:results[-1]["capture_error"]=str(e)
 (ROOT/"results.json").write_text(json.dumps(results,indent=2))
 print(json.dumps(results[-1]),flush=True)
def require_labels(*expected):
 labels=state()["labels"]
 for x in expected:
  assert any(x.casefold() in y.casefold() for y in labels),(x,labels)
 return labels
def page(label,*expected):
 click(label)
 return require_labels(*expected)
def media():
 raw=adb("shell","dumpsys","media_session").decode()
 (ROOT/"media-session.txt").write_text(raw)
 meta=re.search(r"metadata:.*description=(.*)",raw)
 st=re.search(r"state=PlaybackState \{state=(\d+), position=(\d+)",raw)
 return {"state":int(st[1]) if st else None,"position":int(st[2]) if st else None,"description":meta[1] if meta else "", "raw":raw}
def wait_media(episode,seconds=45):
 end=time.monotonic()+seconds
 while time.monotonic()<end:
  m=media()
  if episode in m["description"] and m["position"] is not None and m["position"]>1000:return {k:v for k,v in m.items() if k!="raw"}
  time.sleep(1)
 raise AssertionError(media())
def install_fixture(port):
 raw,ns,parents=dump()
 field=[n for n in ns if n.attrib.get("class")=="android.widget.EditText"]
 assert len(field)==1
 x,y=center(bounds(field[0]));adb("shell","input","tap",str(int(x)),str(int(y)))
 _device(className="android.widget.EditText").set_text(f"http://127.0.0.1:{port}/manifest.json")
 adb("shell","input","keyevent","KEYCODE_BACK")
 adb("shell","input","keyevent","KEYCODE_TAB")
 adb("shell","input","keyevent","KEYCODE_DPAD_CENTER")
 time.sleep(3)
 assert not any("Failed to connect" in x for x in state()["labels"])
 assert not _device(className="android.widget.EditText").get_text(), state()["labels"]
 return {"port":port,"url_cleared":True}
def pause_resume():
 adb("shell","input","keyevent","KEYCODE_MEDIA_PAUSE");time.sleep(.8)
 a=media();time.sleep(1.2);b=media()
 assert a["state"]==2 and b["state"]==2,(a,b)
 assert abs(b["position"]-a["position"])<100
 adb("shell","input","keyevent","KEYCODE_MEDIA_PLAY");time.sleep(2)
 c=media();assert c["state"]==3 and c["position"]>b["position"],c
 return {k:v for k,v in c.items() if k!="raw"}
def show_controls():
 adb("shell","input","keyevent","KEYCODE_DPAD_CENTER");time.sleep(.5)
 return state()["labels"]
def open_control(name):
 labels=show_controls()
 if not any(name.casefold()==x.casefold() for x in labels):
  adb("shell","input","keyevent","KEYCODE_DPAD_DOWN");time.sleep(.5)
 click(name)
 labels=state()["labels"];adb("shell","input","keyevent","KEYCODE_BACK")
 return labels
def next_episode():
 # Use the visible player control; no internal activity or state injection.
 show_controls()
 labels=state()["labels"]
 for label in ["Next episode","Next Episode","Play next episode"]:
  try:
   click(label)
   return wait_media("S1:E2",45)
  except RuntimeError:pass
 # Exercise actual end-of-episode autoplay through standard media fast-forward.
 # Stop sending seek keys as soon as the episode metadata changes.
 for _ in range(20):
  m=media()
  if "S1:E2" in m["description"]:return wait_media("S1:E2",30)
  adb("shell","input","keyevent","KEYCODE_MEDIA_FAST_FORWARD");time.sleep(.35)
 return wait_media("S1:E2",45)
def launch_details():
 adb("shell","am","start","-W","-a","android.intent.action.VIEW","-d","nuvio://detail/series/tt900000001","-n",PKG+"/com.nuvio.tv.MainActivity")
 time.sleep(3)
 return require_labels("Season 1","QA S1 Episode 1")
def start_episode():
 click("QA S1 Episode 1")
 return wait_media("S1:E1",60)

adb("shell","wm","density","213")
for port in [8900,8901]:adb("reverse",f"tcp:{port}",f"tcp:{port}")
adb("logcat","-c")
adb("shell","am","start","-W","-n",PKG+"/com.nuvio.tv.MainActivity",timeout=90)
time.sleep(12)
test("01-home-initial",lambda:require_labels("Home"))
for _ in range(3):adb("shell","input","keyevent","KEYCODE_DPAD_LEFT");time.sleep(.2)
test("02-settings",lambda:page("Settings","Account","Profiles"))
for label,expected in [("Profiles","Manage Profiles"),("Appearance","Color Theme"),("Layout","Home Layout"),("Content & Discovery","Addons"),("Playback","Stream Selection")]:
 test("settings-"+label,lambda label=label,expected=expected:page(label,expected))
test("stream-selection",lambda:page("Stream Selection","Auto-select ready source"))
test("content-discovery",lambda:page("Content & Discovery","Addons"))
test("addons",lambda:page("Addons","Install addon"))
test("install-fast-fixture",lambda:install_fixture(8901))
test("install-slow-fixture",lambda:install_fixture(8900))
urllib.request.urlopen("http://127.0.0.1:8901/control?mode=http").read()
test("fixture-details",launch_details)
test("http-play-episode1",start_episode)
if results[-1]["status"] == "PASS":
 for cycle in range(1,21):
  adb("shell","input","keyevent","KEYCODE_MEDIA_PAUSE")
  time.sleep(.4)
  adb("shell","input","keyevent","KEYCODE_MEDIA_PLAY")
  time.sleep(.6)
  if cycle % 5 == 0:
   (ROOT/f"memory-{cycle}.txt").write_bytes(adb("shell","dumpsys","meminfo",PKG))
   assert adb("shell","pidof",PKG).strip()
test("player-pause-resume",pause_resume)
test("audio-tracks-dialog",lambda:open_control("Audio tracks"))
test("subtitles-dialog",lambda:open_control("Subtitles"))
test("http-next-episode",next_episode)

def providers_observed():
 rows=[json.loads(x) for x in pathlib.Path("qa-fixtures/requests.jsonl").read_text().splitlines()]
 ports={x["port"] for x in rows if x["path"].startswith("/stream/")}
 assert {8900,8901}<=ports,ports
 return sorted(ports)
def play_torrent():
 urllib.request.urlopen("http://127.0.0.1:8901/control?mode=torrent").read()
 adb("shell","am","force-stop",PKG)
 launch_details()
 click("Season 2")
 require_labels("QA S2 Episode 1")
 click("QA S2 Episode 1")
 return wait_media("S2:E1",60)

test("both-providers-observed",providers_observed)
test("native-torrent-season2-episode1",play_torrent)

adb("shell","input","keyevent","KEYCODE_MEDIA_PAUSE")
(ROOT/"final-media.txt").write_bytes(adb("shell","dumpsys","media_session"))
(ROOT/"logcat.txt").write_bytes(adb("logcat","-d","-v","threadtime"))
# Capture outcomes as data. Any failed action remains a failure in the report.
assert all(x["status"]=="PASS" for x in results if x["name"] in ["http-play-episode1","player-pause-resume","http-next-episode"]),results
