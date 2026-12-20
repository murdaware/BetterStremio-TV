package com.betterstremio.tv;
/** Main-thread state machine, independent of Android, so timing can be unit-tested. */
public final class MenuGesture {
    public static final long HOLD_MS=550, DOUBLE_MS=350;
    public static final int NONE=0,SINGLE=1,HOLD=2,DOUBLE=3;
    private boolean down,held,pending,second; private long pressed,released;
    public int down(long now){
        if(down)return NONE;
        int result=NONE;
        if(pending&&now-released>DOUBLE_MS){pending=false;result=SINGLE;}
        second=pending;pending=false;down=true;held=false;pressed=now;return result;
    }
    public int up(long now){
        if(!down)return NONE;down=false;
        if(held){held=false;second=false;return NONE;}
        if(now-pressed>=HOLD_MS){second=false;return HOLD;}
        if(second){second=false;return DOUBLE;}
        pending=true;released=now;return NONE;
    }
    public int timer(long now){
        if(down&&!held&&now-pressed>=HOLD_MS){held=true;second=false;return HOLD;}
        if(!down&&pending&&now-released>=DOUBLE_MS){pending=false;return SINGLE;}
        return NONE;
    }
    public void reset(){down=held=pending=second=false;}
}
