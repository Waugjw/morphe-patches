from pathlib import Path
import zipfile
p='app/morphe/patches/music/interaction/downloads/'
with zipfile.ZipFile('base.mpp') as orig,zipfile.ZipFile('NativeSD2.mpp','w') as out:
 for info in orig.infolist():
  n=info.filename
  b=orig.read(n)
  if n=='META-INF/MANIFEST.MF':b=b.replace('Morphe Personal Test — Oto Boost and Playlist Shelf Fix'.encode(),b'Morphe Personal - Native SD2 Test 2')
  if n=='extensions/music.mpe':b=Path('music.dex').read_bytes()
  if n=='classes.dex':b=Path(n).read_bytes()
  if n==p+'SmartDownloadsPatchKt.class':b=Path('SmartDownloadsPatchKt.class').read_bytes()
  out.writestr(info,b)
 out.write('helper/'+p+'NativeHook.class',p+'NativeHook.class',zipfile.ZIP_DEFLATED)
