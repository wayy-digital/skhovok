# Cuts the app font out of the full Roboto Flex (github.com/google/fonts): python3 tools/font.py full.ttf , then copy /tmp/rf_new.ttf to res/font/roboto_flex.ttf. Run it when a new language needs letters.
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer
from fontTools import subset
import glob,os,sys
src=sys.argv[1]; F='app/src/main/res/font/roboto_flex.ttf'
have=set(TTFont(F).getBestCmap()); f=TTFont(src); full=set(f.getBestCmap())
need=set()
for l in glob.glob('tools/words/*.txt'): need|={ord(c) for c in open(l).read()}
# whole alphabets, for names people type in
extra=set(range(0x370,0x400))|set(range(0x400,0x530))|set(range(0x1EA0,0x1EFA))|{0x218,0x219,0x21A,0x21B,0x1A0,0x1A1,0x1AF,0x1B0,0x110,0x111,0x300,0x301,0x303,0x309,0x323}|set(range(0x100,0x180))
u=(have|((need|extra)&full))
print('missing ro/el/vi/kk still:', ''.join(chr(c) for c in sorted(need-full) if c<0x2000))
print([(a.axisTag,a.minValue,a.defaultValue,a.maxValue) for a in f['fvar'].axes])
f=instancer.instantiateVariableFont(f,{'GRAD':0,'slnt':0,**{k:None for k in ['XOPQ','YOPQ','XTRA','YTUC','YTLC','YTAS','YTDE','YTFI']},'opsz':(14,14,60),'wght':(400,400,900)}); f.save('/tmp/rf_i.ttf'); f=TTFont('/tmp/rf_i.ttf')
o=subset.Options(); o.layout_features=['*']; o.name_IDs=['*']; o.notdef_outline=True
s=subset.Subsetter(o); s.populate(unicodes=u); s.subset(f); f.save('/tmp/rf_new.ttf')
print(os.path.getsize('/tmp/rf_new.ttf'), len(f.getBestCmap()), have-set(f.getBestCmap()), [(a.axisTag,a.minValue,a.defaultValue,a.maxValue) for a in f['fvar'].axes])
