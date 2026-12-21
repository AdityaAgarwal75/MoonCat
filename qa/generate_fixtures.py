from pathlib import Path
import subprocess
from PIL import Image,ImageDraw
root=Path("qa-fixtures");pack=root/"MooncatPlaybackPack";pack.mkdir(parents=True,exist_ok=True)
im=Image.new("RGB",(1280,720),"#172d46");ImageDraw.Draw(im).text((80,100),"MoonCat QA: controlled playback",fill="white");im.save(root/"poster.jpg")
for ep,color in [(1,"navy"),(2,"darkgreen")]:
 subprocess.run(["ffmpeg","-y","-f","lavfi","-i",f"color=c={color}:s=1920x1080:r=24","-f","lavfi","-i","sine=frequency=440:sample_rate=48000","-f","lavfi","-i","sine=frequency=880:sample_rate=48000","-t","150","-map","0:v","-map","1:a","-map","2:a","-c:v","libx264","-preset","ultrafast","-pix_fmt","yuv420p","-c:a","aac","-b:a","48k","-metadata:s:a:0","language=hin","-metadata:s:a:1","language=eng","-movflags","+faststart",str(pack/f"Episode{ep:02d}.mp4")],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
 (root/f"Episode{ep:02d}.srt").write_text(f"1\n00:00:00,000 --> 00:02:30,000\nMoonCat QA Episode {ep} subtitles\n")
