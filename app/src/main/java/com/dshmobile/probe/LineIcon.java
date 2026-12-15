package com.dshmobile.probe;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Single-stroke icons on a 24-unit grid. Construct paths only when binding a row. */
final class LineIcon extends Drawable {
    private final Path path = new Path();
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);

    LineIcon(Context c, String key, int color, int size) {
        setBounds(0,0,Ui.dp(c,size),Ui.dp(c,size));
        pen.setColor(color);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        pen.setStrokeWidth(1.6f);
        switch (key.replace("️","")) {
            case "back": line(10,5,3,12,10,19); line(4,12,21,12); break;
            case "next": line(9,5,16,12,9,19); break;
            case "close": line(6,6,18,18); line(6,18,18,6); break;
            case "eye": path.moveTo(2,12); path.quadTo(12,-2,22,12);
                path.quadTo(12,26,2,12); circle(12,12,3); break;
            case "🔁": case "🔄": case "restart":
                path.addArc(4,4,20,20,-49,295); line(19,3,19,8,14,8); break;
            case "🔐": case "🛡": line(12,2,20,5,20,11,18,17,12,22,6,17,4,11,4,5,12,2);
                line(8,11,11,14,16,9); break;
            case "🧩": line(4,5,9,5); path.cubicTo(7,-.3f,16,-.3f,14,5);
                path.lineTo(19,5); path.lineTo(19,10); path.cubicTo(24,8,24,17,19,15);
                line(19,15,19,20,14,20); path.cubicTo(16,14,7,14,9,20);
                line(9,20,4,20,4,15); path.cubicTo(10,17,10,8,4,10);
                line(4,10,4,5); break;
            case "⚙": case "settings":
                circle(12,12,3); circle(12,12,8);
                for (int i=0;i<8;i++) {
                    float x=(float)Math.cos(i*Math.PI/4), y=(float)Math.sin(i*Math.PI/4);
                    line(12+x*8,12+y*8,12+x*10,12+y*10);
                } break;
            case "🛠": case "🧠": case "⚡":
                line(3,7,6,7); circle(9,7,3); line(12,7,21,7);
                line(3,17,12,17); circle(15,17,3); line(18,17,21,17); break;
            case "📱": rect(6,2,18,22,3); line(11,18,13,18); break;
            case "📷": rect(2,6,22,20,3); line(8,6,10,3,14,3,16,6); circle(12,13,4); break;
            case "🎙": rect(9,2,15,14,3); path.addArc(5,4,19,18,0,180); line(12,18,12,22); break;
            case "🫀": case "📈": line(2,12,7,12,10,4,14,20,17,12,22,12); break;
            case "🌐": circle(12,12,10); path.addOval(8,2,16,22,Path.Direction.CW); line(2,12,22,12); break;
            case "🖼": case "🏝": rect(3,8,17,20,2); line(7,5,7,4,21,4,21,15,20,15); break;
            case "🔌": circle(12,5,3); circle(5,18,3); circle(19,18,3);
                line(10,8,6,15); line(14,8,18,15); line(8,18,16,18); break;
            case "🎨": case "◐": circle(12,12,9); line(12,3,12,21); break;
            case "▶": circle(12,12,10); line(10,8,16,12,10,16,10,8); break;
            case "⬆": line(5,10,12,3,19,10); line(12,3,12,17); line(5,21,19,21); break;
            case "🖥": case ">_": case "terminal": line(4,6,10,12,4,18); line(12,18,21,18); break;
            case "📋": case "📝": rect(5,2,19,22,2); line(9,8,15,8); line(9,13,15,13); break;
            case "📂": line(2,6,2,4,9,4,12,7,22,7,22,20,2,20,2,6); break;
            case "🔑": circle(8,9,5); line(12,12,21,21); line(16,16,18,14); break;
            default: line(2,8,12,3,22,8,12,13,2,8); line(2,13,12,18,22,13);
        }
    }

    private void circle(float x,float y,float r) { path.addCircle(x,y,r,Path.Direction.CW); }
    private void rect(float x,float y,float r,float b,float d) {
        path.addRoundRect(x,y,r,b,d,d,Path.Direction.CW);
    }
    private void line(float... p) {
        path.moveTo(p[0],p[1]);
        for (int i=2;i<p.length;i+=2) path.lineTo(p[i],p[i+1]);
    }
    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        c.save();
        c.translate(b.left,b.top);
        c.scale(b.width()/24f,b.height()/24f);
        c.drawPath(path,pen);
        c.restore();
    }
    @Override public void setAlpha(int alpha) { pen.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter f) { pen.setColorFilter(f); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
