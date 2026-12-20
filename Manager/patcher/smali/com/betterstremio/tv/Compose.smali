.class public final Lcom/betterstremio/tv/Compose;
.super Ljava/lang/Object;

.method public static action(Landroidx/compose/runtime/Composer;)V
    .locals 6
    const/4 v0, 0x0
    sget-object v1, Lcom/stremio/icons/Icons;->INSTANCE:Lcom/stremio/icons/Icons;
    invoke-virtual {v1}, Lcom/stremio/icons/Icons;->getAddons()I
    move-result v1
    new-instance v2, Lcom/betterstremio/tv/Action;
    invoke-direct {v2}, Lcom/betterstremio/tv/Action;-><init>()V
    move-object v3, p0
    const/4 v4, 0x0
    const/4 v5, 0x1
    invoke-static/range {v0 .. v5}, Lcom/stremio/tv/views/player/overlay/ControlButtonKt;->ControlButton(Landroidx/compose/ui/Modifier;ILkotlin/jvm/functions/Function0;Landroidx/compose/runtime/Composer;II)V
    return-void
.end method

.method public static settings(Landroidx/compose/runtime/Composer;)V
    .locals 0
    invoke-static {p0}, Lcom/betterstremio/tv/NativeSettings;->render(Landroidx/compose/runtime/Composer;)V
    return-void
.end method
