#!/usr/bin/env bash
# small test helpers: t.sh shot name | tap "text" | xy x y | texts | adb ...
A="$HOME/Android/Sdk/platform-tools/adb -s emulator-${PORT:-5596}"; cd "$(dirname "$0")/.."; mkdir -p test/run
dump() { $A shell 'uiautomator dump /sdcard/u.xml >/dev/null 2>&1; cat /sdcard/u.xml'; }
case $1 in
shot) $A exec-out screencap -p > test/run/$2.png; engine/venv/bin/python -c "import sys;from PIL import Image;p=sys.argv[1];i=Image.open(p).convert(\"RGB\");i.resize((i.width*2//5,i.height*2//5),Image.LANCZOS).save(p)" test/run/$2.png;;
xy) $A shell input tap $2 $3;;
texts) dump | python3 -c 'import sys,re; print(" | ".join(x for x in re.findall(r"(?:text|content-desc)=\"([^\"]+)\"", sys.stdin.read())))';;
tap) P=$(dump | python3 -c '
import sys,re
t=sys.argv[1]; s=sys.stdin.read(); hit=[m for m in re.finditer(r"<node [^>]*?>",s) if re.search(r"(text|content-desc)=\"[^\"]*"+re.escape(t),m[0])]
hit.sort(key=lambda m: not re.search(r"(text|content-desc)=\""+re.escape(t)+"\"",m[0]))
if not hit: sys.exit("no "+t)
b=list(map(int,re.findall(r"\d+",re.search(r"bounds=\"([^\"]+)",hit[0][0])[1]))); print((b[0]+b[2])//2,(b[1]+b[3])//2)' "$2") && $A shell input tap $P;;
open) $0 tap "$3"; sleep 2; $0 tap "$2" || { $0 tap "Show roots"; sleep 1; $0 tap "Downloads"; sleep 1.5; $0 tap "$2"; }; sleep 2.5;; # open file "button"
adb) shift; $A "$@";;
esac
