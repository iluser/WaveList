import re,sys
s=open('app/src/main/java/com/ilwanlabs/wavelist/I18n.kt').read()
def keys(name):
 m=re.search(name+r' = mapOf\((.*?)\)\n',s,re.S)
 return set(re.findall(r'"([^"]+)" to',m.group(1))) if m else set()
en,zh=keys('EN'),keys('ZH')
print(f"EN {len(en)} ZH {len(zh)} missing-zh {sorted(en-zh)} missing-en {sorted(zh-en)}")
sys.exit(0 if en==zh and en else 1)
