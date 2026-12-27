package com.dshmobile.probe;

/** Local sprite rig. Times are monotonic milliseconds, coordinates are fractions of the frame. */
final class PetMotion {
    static final int COLS=30, ROWS=48;
    final float[] vertices=new float[(COLS+1)*(ROWS+1)*2];
    private final float[] weights=new float[(COLS+1)*(ROWS+1)*6];
    private int pose=-1;
    private boolean builtIn;
    private long start, release=-1000;
    private float tilt;
    private boolean held;

    private static float unit(float v){return Math.min(1f,Math.max(0f,v));}
    private static float wave(double angle){return (float)Math.sin(angle);}
    private static float zone(float x,float y,float rx,float ry){
        float u=x/rx,v=y/ry;
        float q=unit(1-u*u-v*v);
        return q*q;
    }

    void bind(int state,boolean fish,long now){
        if(pose==state && builtIn==fish)return;
        pose=state;
        builtIn=fish;
        start=now;
        // Skin-specific anchors: fringe, lower curls, whale tail, eyes and the notebook.
        int i=0;
        for(int row=0;row<=ROWS;row++)for(int col=0;col<=COLS;col++){
            float x=col/(float)COLS, y=row/(float)ROWS;
            float eyeX=state==1?.445f:.5f;
            float eyeY=state==1?.372f+.14f*(x-eyeX):state==2?.421f:.394f;
            float dy=y-eyeY;
            weights[i++]=unit((.14f-y)*9);
            weights[i++]=zone(Math.abs(x-.5f)-.27f,y-.6f,.17f,.34f);
            weights[i++]=zone(x-.79f,y-.71f,.19f,.18f);
            weights[i++]=state==3?0:dy*unit((.108f-Math.abs(dy))*18)
                    *unit((.09f-Math.abs(Math.abs(x-eyeX)-.071f))*28);
            weights[i++]=zone(x-.5f,y-.58f,.24f,.15f);
            weights[i++]=unit((.73f-y)*4);
        }
    }

    void hold(boolean down,long now){
        if(held && !down)release=now;
        held=down;
    }
    void drag(float dx){tilt=Math.max(-1,Math.min(1,dx*.09f));}

    float lift, angle, scale, sparkle;
    void sample(long now,boolean reduced){
        long age=Math.max(0,now-start);
        float t=age*.001f;
        float bounce=held?0:unit(1-(now-release)/520f);
        float spring=bounce*wave((1-bounce)*7);
        float breath=wave(t*(pose==2?3.7:2.5));
        float cheer=pose==3 && age<950?Math.abs(wave(t*6.614))*unit(1-t*.65f):0;
        float drift=wave(t*1.9);
        lift=held?.026f:.023f*breath+.064f*spring+.085f*cheer;
        angle=held?tilt*10:(pose==1?5.5f:2.6f)*drift+tilt*bounce*7;
        scale=.907f+.015f*breath;
        sparkle=pose==3?unit(1-t*.55f):bounce;
        if(reduced){lift=angle=sparkle=0;scale=1;return;}
        if(!builtIn)return;
        float blink=unit(1-Math.abs((age%3980)-1880)/112f);
        float hair=.028f*wave(t*2.9+.9)+angle*.0015f;
        float tail=.048f*wave(t*(pose==2?7:4.1));
        float nod=pose==2?.018f*wave(t*7):.008f*breath;
        float hands=pose==2?.017f*wave(t*12):0;
        int k=0,i=0;
        for(int row=0;row<=ROWS;row++)for(int col=0;col<=COLS;col++){
            float x=col/(float)COLS,y=row/(float)ROWS;
            float fringe=weights[i++], curls=weights[i++], fin=weights[i++];
            float eye=weights[i++], book=weights[i++], head=weights[i++];
            vertices[k++]=x+hair*(fringe-curls)+head*drift*.009f;
            vertices[k++]=y+tail*fin+nod*head+hands*book-.93f*blink*eye;
        }
    }
}
