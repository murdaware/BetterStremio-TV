"""Apply the 1.14.1 ARM recipe to an apktool -r decoded tree."""
import argparse
from pathlib import Path
p=argparse.ArgumentParser();p.add_argument('tree',type=Path);a=p.parse_args()
root=a.tree
def replace(f,old,new):
    p=root/f;s=p.read_text(encoding='utf8')
    if s.count(old)!=1:raise ValueError(f'anchor count {s.count(old)}: {f} {old[:80]}')
    p.write_text(s.replace(old,new),encoding='utf8')
# MainActivity extends an obfuscated parent with final dispatchKeyEvent, so hook that exact method.
replace('smali/cl.smali','.method public final dispatchKeyEvent(Landroid/view/KeyEvent;)Z\n    .locals 1\n',
'''.method public final dispatchKeyEvent(Landroid/view/KeyEvent;)Z
    .locals 1
    invoke-static {p0,p1}, Lcom/betterstremio/tv/Runtime;->dispatch(Landroid/app/Activity;Landroid/view/KeyEvent;)Z
    move-result v0
    if-eqz v0, :bs_native_dispatch
    const/4 v0, 0x1
    return v0
    :bs_native_dispatch
''')
replace('smali/com/stremio/tv/MainActivity.smali','.method public final onDestroy()V\n    .locals 1\n',
'''.method public final onDestroy()V
    .locals 1
    invoke-static {p0}, Lcom/betterstremio/tv/Runtime;->destroy(Landroid/app/Activity;)V
''')
replace('smali/com/stremio/tv/MainActivity.smali','    invoke-super {p0}, Lmt0;->onResume()V\n','    invoke-super {p0}, Lmt0;->onResume()V\n    invoke-static {p0}, Lcom/betterstremio/tv/Runtime;->init(Landroid/app/Activity;)V\n')
replace('smali/com/stremio/tv/MainActivity.smali','.method public final onCreate(Landroid/os/Bundle;)V\n    .locals 7\n',
'.method public final onCreate(Landroid/os/Bundle;)V\n    .locals 7\n    invoke-static {p0}, Lcom/betterstremio/tv/Runtime;->init(Landroid/app/Activity;)V\n')
# PlayerFragment inherits view creation from pu0. Hook only this class.
replace('smali/pu0.smali','    invoke-direct {p2, v0}, Lcv0;-><init>(Landroid/content/Context;)V\n',
'''    invoke-direct {p2, v0}, Lcv0;-><init>(Landroid/content/Context;)V
    instance-of v0, p0, Lcom/stremio/tv/views/player/PlayerFragment;
    if-eqz v0, :bs_not_player
    invoke-static {p2}, Lcom/betterstremio/tv/Runtime;->attach(Landroid/view/View;)Landroid/view/View;
    :bs_not_player
''')
# Compose player controller is the stable remembered dc5 object.
replace('smali/kf5.smali','    check-cast v9, Ldc5;\n','    check-cast v9, Ldc5;\n    invoke-static {v9}, Lcom/betterstremio/tv/Runtime;->track(Ljava/lang/Object;)V\n')
# Add native settings category before list is sealed.
replace('smali/xj6.smali','    invoke-static {v8}, Lmq0;->j(Lo04;)Lo04;\n',
'''    new-instance v4, Lp65;
    const-string v10, "betterstremio"
    const-string v2, "BetterStremio"
    invoke-direct {v4,v10,v2}, Lp65;-><init>(Ljava/lang/Object;Ljava/lang/Object;)V
    invoke-virtual {v8,v4}, Lo04;->add(Ljava/lang/Object;)Z
    invoke-static {v8}, Lmq0;->j(Lo04;)Lo04;
''')
replace('smali/wj6.smali','    invoke-virtual {v1}, Ljava/lang/String;->hashCode()I\n',
'''    const-string v2, "betterstremio"
    invoke-virtual {v1,v2}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v2
    if-eqz v2, :bs_regular_tab
    const v2, 0x5b570201
    invoke-virtual {v6,v2}, Lsp2;->a0(I)V
    invoke-static {v6}, Lcom/betterstremio/tv/NativeSettings;->render(Ljava/lang/Object;)V
    const/4 v2, 0x0
    invoke-virtual {v6,v2}, Lsp2;->q(Z)V
    goto/16 :goto_7
    :bs_regular_tab
    invoke-virtual {v1}, Ljava/lang/String;->hashCode()I
''')
# Native player control row: insert before its layout node is closed, using original icon Button component.
replace('smali_classes3/n21.smali','    .line 56\n    invoke-virtual {v2, v9}, Lsp2;->q(Z)V\n',
'''    invoke-static {v2}, Lcom/betterstremio/tv/BSAction;->render(Lsp2;)V
    .line 56
    invoke-virtual {v2, v9}, Lsp2;->q(Z)V
''')
f=root/'smali_classes3/com/betterstremio/tv/BSAction.smali';f.parent.mkdir(parents=True,exist_ok=True)
f.write_text('''.class public final Lcom/betterstremio/tv/BSAction;
.super Ljava/lang/Object;
.implements Lmn2;

.method public constructor <init>()V
    .locals 0
    invoke-direct {p0}, Ljava/lang/Object;-><init>()V
    return-void
.end method

.method public final invoke()Ljava/lang/Object;
    .locals 1
    invoke-static {}, Lcom/betterstremio/tv/Runtime;->openActions()V
    sget-object v0, Lir7;->a:Lir7;
    return-object v0
.end method

.method public static render(Lsp2;)V
    .locals 6
    const/4 v0, 0x0
    const v1, 0x7f08005e
    new-instance v2, Lcom/betterstremio/tv/BSAction;
    invoke-direct {v2}, Lcom/betterstremio/tv/BSAction;-><init>()V
    move-object v3,p0
    const/4 v4, 0x0
    const/4 v5, 0x1
    invoke-static/range {v0 .. v5}, Lrt8;->d(Lim4;ILmn2;Lsp2;II)V
    return-void
.end method
''')
# Clone provider and transformation references. Do not alter source identifiers in Kotlin metadata.
replace('smali/com/stremio/tv/providers/MediaContentProvider.smali','"com.stremio.one.content"','"com.bstremio.tv.content"')
replace('smali/pi7.smali','"com.stremio.one.TransparentTrimTransformation"','"com.bstremio.tv.TransparentTrimTransformation"')
print('All 1.14.1 patch anchors matched exactly.')
