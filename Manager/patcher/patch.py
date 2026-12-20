#!/usr/bin/env python3
"""Patch the inspected official ARM64 Android TV APK; original is never overwritten."""
import argparse, hashlib, os, pathlib, re, shutil, subprocess, tempfile, zipfile, json
from manifest_patch import patch_manifest
BASE=pathlib.Path(__file__).resolve().parent
SHA={'caaf4faba423a47c3174eda08b94057956ce32af616c6377b3485f4f5dec993c','e18a5405bb53e12a903ff477457318b8f8d3c8e1995e0a4c3ff5d8893d1ccf0b'}
def digest(p):
 h=hashlib.sha256()
 with p.open('rb') as f:
  for block in iter(lambda:f.read(1024*1024),b''):h.update(block)
 return h.hexdigest()
def run(*args):subprocess.run([str(x) for x in args],check=True)
def edit_method(file,signature,old,new):
 s=file.read_text(encoding='utf-8')
 pattern=r'(?ms)^\.method '+re.escape(signature)+r'\n.*?^\.end method$'
 hits=list(re.finditer(pattern,s))
 if len(hits)!=1:raise RuntimeError('Unexpected method layout: '+signature)
 m=hits[0];body=m.group()
 if body.count(old)!=1:raise RuntimeError('Unexpected instruction layout: '+signature)
 file.write_text(s[:m.start()]+body.replace(old,new)+s[m.end():],encoding='utf-8')
def patch_tree(tree):
 p=tree/'smali/com/stremio'
 edit_method(p/'tv/views/player/PlayerFragment.smali',
 'public onCreateView(Landroid/view/LayoutInflater;Landroid/view/ViewGroup;Landroid/os/Bundle;)Landroid/view/View;',
 '    return-object v0',
 '    invoke-static {v0}, Lcom/betterstremio/tv/Runtime;->attach(Landroid/view/View;)Landroid/view/View;\n\n    move-result-object v0\n\n    return-object v0')
 edit_method(p/'common/players/PlaybackManager.smali',
 'public final setPlayer(Lcom/stremio/common/players/Player;)V',
 '    return-void',
 '    invoke-static {p0}, Lcom/betterstremio/tv/Runtime;->track(Ljava/lang/Object;)V\n\n    return-void')
 # Do not hook release() if it has multiple return points; capture at entry.
 edit_method(p/'common/players/PlaybackManager.smali','public final release()V',
 '    .locals 5\n','    .locals 5\n\n    invoke-static {p0}, Lcom/betterstremio/tv/Runtime;->release(Ljava/lang/Object;)V\n')
 # Add native player action inside the existing Compose Row.
 controls=p/'tv/views/player/overlay/ControlsKt.smali'
 anchor='    .line 65\n    invoke-static {v11}, Landroidx/compose/runtime/ComposerKt;->sourceInformationMarkerEnd(Landroidx/compose/runtime/Composer;)V'
 raw=controls.read_text(encoding='utf-8')
 if raw.count(anchor)!=1:raise RuntimeError('Unexpected controls row')
 controls.write_text(raw.replace(anchor,'    invoke-static {v11}, Lcom/betterstremio/tv/Compose;->action(Landroidx/compose/runtime/Composer;)V\n\n'+anchor),encoding='utf-8')
 edit_method(p/'tv/views/settings/SettingsFragment.smali',
 'public onCreateView(Landroid/view/LayoutInflater;Landroid/view/ViewGroup;Landroid/os/Bundle;)Landroid/view/View;',
 '    return-object v0',
 '    invoke-static {v0}, Lcom/betterstremio/tv/NativeSettings;->init(Landroid/view/View;)V\n    return-object v0')
 # Add a real Settings tab, then route that tab into native Compose rows.
 page=p/'tv/views/settings/SettingsPageKt.smali'
 raw=page.read_text(encoding='utf-8')
 anchor='    .line 109\n    invoke-static {v6}, Lkotlin/collections/CollectionsKt;->build(Ljava/util/List;)Ljava/util/List;'
 insert='    new-instance v5, Lkotlin/Pair;\n    const-string v10, "betterstremio"\n    const-string v3, "BetterStremio"\n    invoke-direct {v5,v10,v3}, Lkotlin/Pair;-><init>(Ljava/lang/Object;Ljava/lang/Object;)V\n    invoke-interface {v6,v5}, Ljava/util/List;->add(Ljava/lang/Object;)Z\n\n'
 if raw.count(anchor)!=1:raise RuntimeError('Unexpected Settings tab list')
 raw=raw.replace(anchor,insert+anchor)
 # Existing lambda routes six built-in tab IDs using a hash switch. Add a branch
 # before the switch, keeping the original trace/replacement group balance.
 anchor='    .line 159\n    :cond_3\n    invoke-virtual {v0}, Ljava/lang/String;->hashCode()I'
 insert='    .line 159\n    :cond_3\n    const-string v1, "betterstremio"\n    invoke-virtual {v0,v1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z\n    move-result v1\n    if-eqz v1, :bs_other_tab\n    const v1, 0x5b570201\n    invoke-interface {v6,v1}, Landroidx/compose/runtime/Composer;->startReplaceGroup(I)V\n    invoke-static {v6}, Lcom/betterstremio/tv/Compose;->settings(Landroidx/compose/runtime/Composer;)V\n    invoke-interface {v6}, Landroidx/compose/runtime/Composer;->endReplaceGroup()V\n    goto/16 :goto_4\n    :bs_other_tab\n    invoke-virtual {v0}, Ljava/lang/String;->hashCode()I'
 if raw.count(anchor)!=1:raise RuntimeError('Unexpected Settings tab content')
 page.write_text(raw.replace(anchor,insert),encoding='utf-8')
 shutil.copytree(BASE/'smali',tree/'smali',dirs_exist_ok=True)
def patch_activity(tree):
 f=tree/'smali/com/stremio/tv/MainActivity.smali'
 raw=f.read_text()
 if 'dispatchKeyEvent(Landroid/view/KeyEvent;)Z' in raw:raise RuntimeError('Activity dispatch already present')
 raw += """
.method public dispatchKeyEvent(Landroid/view/KeyEvent;)Z
    .locals 1
    invoke-static {p0,p1}, Lcom/betterstremio/tv/Runtime;->dispatch(Landroid/app/Activity;Landroid/view/KeyEvent;)Z
    move-result v0
    if-eqz v0, :native
    const/4 v0, 0x1
    return v0
    :native
    invoke-super {p0,p1}, Landroidx/appcompat/app/AppCompatActivity;->dispatchKeyEvent(Landroid/view/KeyEvent;)Z
    move-result v0
    return v0
.end method
"""
 f.write_text(raw)
 edit_method(f,'protected onDestroy()V','    .locals 2\n','    .locals 2\n\n    invoke-static {p0}, Lcom/betterstremio/tv/Runtime;->destroy(Landroid/app/Activity;)V\n')
def main():
 ap=argparse.ArgumentParser()
 ap.add_argument('apk',type=pathlib.Path);ap.add_argument('output',type=pathlib.Path)
 ap.add_argument('--apktool',type=pathlib.Path,required=True);ap.add_argument('--build-tools',type=pathlib.Path,required=True)
 ap.add_argument('--keystore',type=pathlib.Path,required=True);ap.add_argument('--alias',default='betterstremio')
 a=ap.parse_args();src=a.apk.resolve();dst=a.output.resolve()
 if src==dst or dst.exists():raise SystemExit('Choose a new output filename; never overwrite an APK.')
 if digest(src) not in SHA:raise SystemExit('Unsupported APK hash. This patch is pinned to official TV 1.10.4 ARM / ARM64.')
 if not os.environ.get('BS_KEY_PASSWORD'):raise SystemExit('Set BS_KEY_PASSWORD to your keystore and key password.')
 apksigner=a.build_tools/('apksigner.bat' if os.name=='nt' else 'apksigner')
 zipalign=a.build_tools/('zipalign.exe' if os.name=='nt' else 'zipalign')
 # Original APK pinned to exact hash and verify signature prior to editing.
 run(apksigner,'verify',src)
 run('node',BASE/'runtime/build-overlay.mjs')
 with tempfile.TemporaryDirectory(prefix='bstv-') as t:
  work=pathlib.Path(t);patched={}
  for dex,patcher in [('classes5.dex',patch_activity),('classes6.dex',patch_tree)]:
   tiny=work/(dex+'.apk');tree=work/(dex+'-decoded')
   with zipfile.ZipFile(src) as z,zipfile.ZipFile(tiny,'w') as o:
    o.writestr('classes.dex',z.read(dex));o.writestr('AndroidManifest.xml',z.read('AndroidManifest.xml'))
   run('java','-jar',a.apktool,'d','-r','-f',tiny,'-o',tree)
   patcher(tree)
   rebuilt=work/(dex+'-patched.apk')
   run('java','-jar',a.apktool,'b',tree,'-o',rebuilt)
   with zipfile.ZipFile(rebuilt) as z:patched[dex]=z.read('classes.dex')
  unsigned=work/'unsigned.apk';aligned=work/'aligned.apk'
  with zipfile.ZipFile(src) as old,zipfile.ZipFile(unsigned,'w',allowZip64=False) as out:
   abi='ARM64' if any(n.startswith('lib/arm64-v8a/') for n in old.namelist()) else 'ARM'
   version=json.loads((BASE/'runtime/release.json').read_text())['version']
   for info in old.infolist():
    n=info.filename
    if re.match(r'^META-INF/[^/]+\.(RSA|DSA|EC|SF)$',n,re.I) or n.upper()=='META-INF/MANIFEST.MF':continue
    if n in ('classes10.dex','assets/betterstremio-tv/index.html','assets/betterstremio-tv/settings.json'):raise RuntimeError('Existing runtime found')
    out.writestr(info,patched[n] if n in patched else patch_manifest(old.read(n)) if n=='AndroidManifest.xml' else old.read(n))
   out.write(BASE/'runtime-dex/classes.dex','classes10.dex',compress_type=zipfile.ZIP_DEFLATED)
   out.write(BASE/'assets/index.html','assets/betterstremio-tv/index.html',compress_type=zipfile.ZIP_DEFLATED)
   out.writestr('assets/betterstremio-tv/apk-release.json',json.dumps({'version':version,'abi':abi}),compress_type=zipfile.ZIP_DEFLATED)
   out.write(BASE/'assets/settings.json','assets/betterstremio-tv/settings.json',compress_type=zipfile.ZIP_DEFLATED)
  run(zipalign,'-P','16','-f','4',unsigned,aligned)
  signed=work/'signed.apk'
  run(apksigner,'sign','--ks',a.keystore,'--ks-key-alias',a.alias,'--ks-pass','env:BS_KEY_PASSWORD','--key-pass','env:BS_KEY_PASSWORD','--out',signed,aligned)
  run(apksigner,'verify','--verbose',signed)
  run(zipalign,'-c','-P','16','4',signed)
  dst.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(signed,dst)
  print('Patched APK:',dst,'SHA-256:',digest(dst))
if __name__=='__main__':main()
