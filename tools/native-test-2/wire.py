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

p=sd.parent/'downloads/InAppDownloadState.smali'
s=p.read_text()
i=s.index('\n',s.index('.registers',s.index(' setTrackStore(')))
Path('extedit/'+p.name).write_text(s[:i]+'\n    invoke-static {p0}, Lapp/morphe/extension/music/patches/HistorySync;->bindStore(Lapp/morphe/extension/music/patches/downloads/InAppDownloadState$TrackStore;)V\n'+s[i:])

# Keep the personal MPP's ABI, but replace the worker's optimistic path.
def body(text, signature, code):
    start=text.index('\n',text.index(signature))
    end=text.index('.end method',start)
    return text[:start]+'\n'+code+'\n'+text[end:]
prefix='Lapp/morphe/extension/music/patches/'
manager=prefix+'smartdownloads/SmartDownloadsManager;'
patch=prefix+'smartdownloads/SmartDownloadsPatch;'
trial=prefix+'HistoryTransfer;'
p=Path('extedit/SmartDownloadsManager.smali')
s=body(p.read_text(),'.method public syncWithOfflineStorage()V','    .registers 1\n    return-void')
s+='''
.method public trialEnabled()Z
    .registers 2
    sget-object v0, Lapp/morphe/extension/music/settings/Settings;->SMART_DOWNLOADS:Lapp/morphe/extension/shared/settings/BooleanSetting;
    invoke-virtual {v0}, Lapp/morphe/extension/shared/settings/BooleanSetting;->get()Ljava/lang/Boolean;
    move-result-object v0
    invoke-virtual {v0}, Ljava/lang/Boolean;->booleanValue()Z
    move-result v0
    return v0
.end method
'''
p.write_text(s)
p=sd/'SmartDownloadsPatch.smali'
s=body(p.read_text(),'.method public static canRemoveTracks()Z','    .registers 1\n    const/4 v0, 0x0\n    return v0')
s=body(s,'.method public static removeTrack(Ljava/lang/String;)V','    .registers 1\n    return-void')
s=body(s,'.method public static saveTrack(Ljava/lang/String;)Z',f'''    .registers 2
    invoke-static {{p1, p0}}, {trial}->start({manager}Ljava/lang/String;)V
    return-void''').replace('.method public static saveTrack(Ljava/lang/String;)Z',f'.method public static saveTrack(Ljava/lang/String;{manager})V')
Path('extedit/'+p.name).write_text(s)
p=sd/'SmartDownloadWorker.smali'
s=p.read_text()
at=s.index('    sget-object v1,',s.index('.method private processNext()V'))
s=s[:at]+f"""    invoke-static {{}}, {trial}->busy()Z
    move-result v1
    if-eqz v1, :trial_ready
    return-void
    :trial_ready
"""+s[at:]
i=s.index('    :try_start_5b' ,s.index('.method private processNext()V'))
j=s.index('    :goto_b3',i)
s=s[:i]+f'''    iget-object v1, v2, {prefix}smartdownloads/SmartDownloadWorker$QueueItem;->videoId:Ljava/lang/String;
    iget-object v3, p0, {prefix}smartdownloads/SmartDownloadWorker;->manager:{manager}
    invoke-static {{v1, v3}}, {patch}->saveTrack(Ljava/lang/String;{manager})V
    return-void
'''+s[j:]
for sig in ['.method private synthetic lambda$scheduleVerify$10(','.method private scheduleVerify(']:
    s=body(s,sig,'    .registers 3\n    return-void')
assert 'OfflineVideoExporter;->isExportable' not in s
Path('extedit/'+p.name).write_text(s)
p=sd.parent/'DownloadsPatch.smali'
s=body(p.read_text(),'.method public static replaceDeclinedOfflinePlayerResponse(', '    .registers 3\n    const/4 v0, 0x0\n    return-object v0')
s+='''
.method public static unlockOfflineability(Ljava/lang/Object;)[B
    .registers 2
    invoke-static {}, Lapp/morphe/extension/music/patches/HistoryTransfer;->originalOnly()Z
    move-result v0
    if-eqz v0, :manual
    const/4 v0, 0x0
    return-object v0
    :manual
    invoke-static {p0}, Lapp/morphe/extension/shared/patches/BaseInAppDownloadsPatch;->unlockOfflineability(Ljava/lang/Object;)[B
    move-result-object v0
    return-object v0
.end method
'''
Path('extedit/'+p.name).write_text(s)
