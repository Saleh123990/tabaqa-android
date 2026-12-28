import sys
from PIL import Image
a=[Image.open(f"test/run/{i}.png") for i in sys.argv[1:]]; w=Image.new("RGB",(sum(x.width for x in a),max(x.height for x in a))); x=0
for i in a: w.paste(i,(x,0)); x+=i.width
w.save("test/run/s.png")
