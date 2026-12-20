.class public final Lcom/betterstremio/tv/Action;
.super Ljava/lang/Object;
.implements Lkotlin/jvm/functions/Function0;
.method public constructor <init>()V
    .locals 0
    invoke-direct {p0}, Ljava/lang/Object;-><init>()V
    return-void
.end method
.method public invoke()Ljava/lang/Object;
    .locals 1
    invoke-static {}, Lcom/betterstremio/tv/Runtime;->openActions()V
    sget-object v0, Lkotlin/Unit;->INSTANCE:Lkotlin/Unit;
    return-object v0
.end method
