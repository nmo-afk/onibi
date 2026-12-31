package tv.onibi.app;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** Small line icons, independent of emoji/font support on Fire OS. */
final class WeatherIcon extends Drawable {
    private final int code;
    private final boolean day;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    WeatherIcon(Weather.Reading reading, int color) {
        code = reading.code; day = reading.day; p.setColor(color);
    }
    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        draw(c, b.left, b.top, Math.min(b.width(), b.height()), code, day, p, p.getColor());
    }
    @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { p.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    static void draw(Canvas c, float x, float y, float size, int code, boolean day, Paint p, int color) {
        c.save();
        c.translate(x, y); c.scale(size / 24, size / 24);
        p.setColor(color); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.65f);
        p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        if (code == 0 || code == 1 || code == 2) {
            float sx = code == 0 ? 12 : 7, sy = code == 0 ? 12 : 7;
            if (day) {
                c.drawCircle(sx, sy, 3.5f, p);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    float dx = (float)Math.cos(a), dy = (float)Math.sin(a);
                    c.drawLine(sx + 5*dx, sy + 5*dy, sx + 6.5f*dx, sy + 6.5f*dy, p);
                }
            } else {
                c.drawArc(sx-5,sy-5,sx+5,sy+5,-65,255,false,p);
                c.drawArc(sx+1,sy-7,sx+9,sy+1,85,115,false,p);
            }
        }
        if (code != 0) {
            float cy = code == 1 || code == 2 ? 16 : 11;
            c.drawArc(4,cy-2,11,cy+5,90,190,false,p);
            c.drawArc(8,cy-7,18,cy+3,180,180,false,p);
            c.drawArc(15,cy-2,22,cy+5,-90,180,false,p);
            c.drawLine(7,cy+5,18,cy+5,p);
            if (code == 45 || code == 48) {
                c.drawLine(5,19,21,19,p); c.drawLine(8,22,18,22,p);
            } else if (code >= 95) {
                c.drawLine(13,15,10,20,p); c.drawLine(10,20,14,20,p); c.drawLine(14,20,11,23,p);
            } else if ((code >= 71 && code <= 77) || code == 85 || code == 86) {
                for (int i=0;i<3;i++) c.drawCircle(7+5*i,19+i%2*2,0.8f,p);
            } else if (code >= 51) {
                for (int i=0;i<3;i++) c.drawLine(7+5*i,18,5+5*i,22,p);
            }
        }
        p.setStyle(Paint.Style.FILL);
        c.restore();
    }
}
