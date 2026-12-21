from pathlib import Path
sd=Path('sm/app/morphe/extension/music/patches/smartdownloads')
h='Lapp/morphe/extension/music/patches/smartdownloads/NativeConditions;'
p=sd/'SmartDownloadsManager.smali'
s=p.read_text()
def check(reg,label):
 return f'''    invoke-static {{}}, Lapp/morphe/extension/shared/Utils;->getContext()Landroid/content/Context;
    move-result-object {reg}
    invoke-static {{{reg}}}, {h}->cleanup(Landroid/content/Context;)Z
    move-result {reg}
    if-eqz {reg}, :{label}
'''
i=s.index('    invoke-static {}, Ljava/lang/System;->currentTimeMillis',s.index('.method private runMaintenance'))
j=s.index('    invoke-static {}, Lapp/morphe/extension/music/patches/smartdownloads/SmartDownloadsPatch;->canRemoveTracks',i)
s=s[:i]+check('v2','cond_b6')+s[j:]
i=s.index('    sget-object v2, Lapp/morphe/extension/music/settings/Settings;->SMART_DOWNLOADS_RESET_DAYS',i)
s=s[:i]+s[s.index('    :cond_3c',i):]
i=s.index('    sget-object v4, Lapp/morphe/extension/music/patches/smartdownloads/SmartCleanupEngine$CleanupMode;->AUTOMATIC',i)
s=s[:i]+s[s.index('    :cond_88',i):]
i=s.index('    :cond_1f\n',s.index('.method public makeRoomForNewTrack'))+len('    :cond_1f\n')
s=s[:i]+check('v1','cond_4a')+s[i:]
Path('extedit/'+p.name).write_text(s)
p=sd/'../../settings/preference/SmartDownloadsStatusPreference.smali'
s=p.read_text()
i=s.index('    return-void',s.index('.method public constructor'))
Path('extedit/'+p.name).write_text(s[:i]+'    invoke-static {p0}, '+h+'->attach(Landroid/preference/Preference;)V\n'+s[i:])
p=next(Path('pt').rglob('SmartDownloadsPatchKt.smali'))
s=p.read_text()
i=s.index('\n',s.index('.registers',s.index('.method private static final smartDownloadsPatch$lambda$0$0()')))
Path('ptedit/'+p.name).write_text(s[:i]+'\n    invoke-static {}, Lapp/morphe/patches/music/interaction/downloads/NativeHook;->install()V\n'+s[i:])

p=sd.parent/'AndroidAutoPatch.smali'
s=p.read_text()
a=s.index(' setPhoneBrowseClient(')
i=s.index('\n',s.index('.registers',a))
typ=s[a:s.index(')',a)].split('(')[1]
Path('extedit/'+p.name).write_text(s[:i]+'\n    invoke-static {p0}, Lapp/morphe/extension/music/patches/HistoryCheck;->bind('+typ+')V\n'+s[i:])
p=sd.parent/'AndroidAutoBrowseResponseParser.smali'
s=p.read_text().replace('.method private static sectionList(','.method public static sectionList(')
Path('extedit/'+p.name).write_text(s)

# Do not rewrite DownloadsPatch, InAppDownloadState or the 1.0 worker.
# PPSV cannot establish exclusive ownership of a file.
def body(text, signature, code):
    start=text.index('\n',text.index(signature))
    end=text.index('.end method',start)
    return text[:start]+'\n'+code+'\n'+text[end:]
p=sd/'SmartDownloadsPatch.smali'
s=body(p.read_text(),'.method public static canRemoveTracks()Z','    .registers 1\n    const/4 v0, 0x0\n    return v0')
s=body(s,'.method public static removeTrack(Ljava/lang/String;)V','    .registers 1\n    return-void')
Path('extedit/'+p.name).write_text(s)

# Only observe the original command and already-existing rewrite markers.
p=sd.parent/'DownloadsPatch.smali'
s=p.read_text()
methods={
 ' replaceDownloadCommand(Lcom/google/protobuf/MessageLite;Ljava/util/Map;)':
  'invoke-static {p0,p1}, Lapp/morphe/extension/music/patches/HistoryManual;->original(Ljava/lang/Object;Ljava/util/Map;)V',
 ' replaceOfflineUpsell(Lcom/google/protobuf/MessageLite;Ljava/lang/Object;)':
  'invoke-static {p0,p1}, Lapp/morphe/extension/music/patches/HistoryManual;->upsell(Ljava/lang/Object;Ljava/lang/Object;)V',
}
for signature,invoke in methods.items():
    start=s.index(signature)
    i=s.index('\n',s.index('.registers',start))
    # Keep the existing try regions and registers intact.
    # invoke-range handles methods whose parameter registers exceed v15.
    if '{p0,p1}' in invoke:
        invoke=invoke.replace('invoke-static {p0,p1}', 'invoke-static/range {p0 .. p1}')
    else:
        invoke=invoke.replace('invoke-static {p0}', 'invoke-static/range {p0 .. p0}')
    s=s[:i]+'\n    '+invoke+'\n'+s[i:]
i=s.index('    invoke-static {p0}, Lapp/morphe/extension/music/patches/DownloadsPatch;->saveVideoCommand',
          s.index('.method private static videoDownload('))
s=s[:i]+'    invoke-static {p0}, Lapp/morphe/extension/music/patches/HistoryManual;->generated(Ljava/lang/String;)V\n'+s[i:]
i=s.index('    move-result-object p0',s.index('->replaceOfflineUpsell(Lcom/google/protobuf/MessageLite;Ljava/lang/Object;)[B',
          s.index('.method public static replaceOfflineUpsell(')))
i=s.index('\n',i)
s=s[:i]+'\n    invoke-static {p0}, Lapp/morphe/extension/music/patches/HistoryManual;->replaced(Ljava/lang/Object;)V'+s[i:]
Path('extedit/'+p.name).write_text(s)
