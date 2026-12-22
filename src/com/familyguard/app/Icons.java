package com.familyguard.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;

/** Monochrome line icons drawn in code (v3.4.0): replaces emoji as
 *  the icon system. One stroke weight, one color (theme-tinted by
 *  caller), consistent 24dp grid. No third-party assets. */
final class Icons {
    private Icons() {}

    static BitmapDrawable drawable(Context ctx, String name, int color,
                                  int sizeDp) {
        float density = ctx.getResources().getDisplayMetrics().density;
        int px = Math.max(1, Math.round(sizeDp * density));
        Bitmap bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(px * 0.085f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        float u = px / 24f; // 24-unit grid
        draw(c, p, name, u);
        BitmapDrawable d = new BitmapDrawable(ctx.getResources(), bmp);
        d.setBounds(0, 0, px, px);
        return d;
    }

    private static void line(Canvas c, Paint p, float u,
                             float x1, float y1, float x2, float y2) {
        c.drawLine(x1 * u, y1 * u, x2 * u, y2 * u, p);
    }

    private static void circle(Canvas c, Paint p, float u,
                               float cx, float cy, float r) {
        c.drawCircle(cx * u, cy * u, r * u, p);
    }

    private static void rrect(Canvas c, Paint p, float u, float l,
                              float t, float r, float b, float rad) {
        c.drawRoundRect(new RectF(l * u, t * u, r * u, b * u),
                rad * u, rad * u, p);
    }

    private static void draw(Canvas c, Paint p, String name, float u) {
        if ("eye".equals(name)) {
            Path path = new Path();
            path.moveTo(2.5f * u, 12 * u);
            path.quadTo(7 * u, 5.5f * u, 12 * u, 5.5f * u);
            path.quadTo(17 * u, 5.5f * u, 21.5f * u, 12 * u);
            path.quadTo(17 * u, 18.5f * u, 12 * u, 18.5f * u);
            path.quadTo(7 * u, 18.5f * u, 2.5f * u, 12 * u);
            c.drawPath(path, p);
            circle(c, p, u, 12, 12, 3.2f);
        } else if ("lock".equals(name)) {
            rrect(c, p, u, 5, 10.5f, 19, 20.5f, 2);
            Path path = new Path();
            path.moveTo(8 * u, 10.5f * u);
            path.lineTo(8 * u, 8 * u);
            path.arcTo(new RectF(8 * u, 3.5f * u, 16 * u, 12.5f * u),
                    180, 180);
            path.lineTo(16 * u, 10.5f * u);
            c.drawPath(path, p);
            circle(c, p, u, 12, 15.5f, 1.4f);
        } else if ("chart".equals(name)) {
            line(c, p, u, 4, 4, 4, 20);
            line(c, p, u, 4, 20, 20.5f, 20);
            line(c, p, u, 8.5f, 20, 8.5f, 13);
            line(c, p, u, 12.5f, 20, 12.5f, 8);
            line(c, p, u, 16.5f, 20, 16.5f, 11);
        } else if ("gear".equals(name)) {
            circle(c, p, u, 12, 12, 3.4f);
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4;
                float x1 = 12 + (float) Math.cos(a) * 6.2f;
                float y1 = 12 + (float) Math.sin(a) * 6.2f;
                float x2 = 12 + (float) Math.cos(a) * 9.2f;
                float y2 = 12 + (float) Math.sin(a) * 9.2f;
                line(c, p, u, x1, y1, x2, y2);
            }
        } else if ("camera".equals(name)) {
            rrect(c, p, u, 3, 7.5f, 21, 19, 2.5f);
            Path path = new Path();
            path.moveTo(8.5f * u, 7.5f * u);
            path.lineTo(10 * u, 4.5f * u);
            path.lineTo(14 * u, 4.5f * u);
            path.lineTo(15.5f * u, 7.5f * u);
            c.drawPath(path, p);
            circle(c, p, u, 12, 13.2f, 3.4f);
        } else if ("ban".equals(name)) {
            circle(c, p, u, 12, 12, 8.8f);
            line(c, p, u, 5.8f, 5.8f, 18.2f, 18.2f);
        } else if ("check".equals(name)) {
            circle(c, p, u, 12, 12, 8.8f);
            Path path = new Path();
            path.moveTo(8 * u, 12.5f * u);
            path.lineTo(11 * u, 15.5f * u);
            path.lineTo(16.5f * u, 8.8f * u);
            c.drawPath(path, p);
        } else if ("shield".equals(name)) {
            Path path = new Path();
            path.moveTo(12 * u, 3 * u);
            path.lineTo(19 * u, 5.5f * u);
            path.lineTo(19 * u, 11 * u);
            path.quadTo(19 * u, 17.5f * u, 12 * u, 21 * u);
            path.quadTo(5 * u, 17.5f * u, 5 * u, 11 * u);
            path.lineTo(5 * u, 5.5f * u);
            path.close();
            c.drawPath(path, p);
            Path tick = new Path();
            tick.moveTo(8.8f * u, 12 * u);
            tick.lineTo(11.2f * u, 14.4f * u);
            tick.lineTo(15.4f * u, 9.6f * u);
            c.drawPath(tick, p);
        } else if ("book".equals(name)) {
            Path path = new Path();
            path.moveTo(12 * u, 6 * u);
            path.quadTo(8 * u, 3.8f * u, 4 * u, 4.5f * u);
            path.lineTo(4 * u, 19 * u);
            path.quadTo(8 * u, 18.2f * u, 12 * u, 20 * u);
            path.quadTo(16 * u, 18.2f * u, 20 * u, 19 * u);
            path.lineTo(20 * u, 4.5f * u);
            path.quadTo(16 * u, 3.8f * u, 12 * u, 6 * u);
            c.drawPath(path, p);
            line(c, p, u, 12, 6, 12, 20);
        } else if ("chat".equals(name)) {
            rrect(c, p, u, 3.5f, 4.5f, 20.5f, 16, 3);
            Path path = new Path();
            path.moveTo(8 * u, 16 * u);
            path.lineTo(8 * u, 20.5f * u);
            path.lineTo(13 * u, 16 * u);
            c.drawPath(path, p);
            line(c, p, u, 7.5f, 9, 16.5f, 9);
            line(c, p, u, 7.5f, 12.5f, 13.5f, 12.5f);
        } else if ("home".equals(name)) {
            Path path = new Path();
            path.moveTo(4 * u, 11 * u);
            path.lineTo(12 * u, 4 * u);
            path.lineTo(20 * u, 11 * u);
            c.drawPath(path, p);
            Path body = new Path();
            body.moveTo(6.5f * u, 9.5f * u);
            body.lineTo(6.5f * u, 20 * u);
            body.lineTo(17.5f * u, 20 * u);
            body.lineTo(17.5f * u, 9.5f * u);
            c.drawPath(body, p);
        } else if ("cloud".equals(name)) {
            Path path = new Path();
            path.moveTo(7 * u, 18.5f * u);
            path.arcTo(new RectF(3.5f * u, 11 * u, 11 * u, 18.5f * u),
                    90, 180);
            path.arcTo(new RectF(8 * u, 5.5f * u, 17 * u, 14.5f * u),
                    180, 180);
            path.arcTo(new RectF(14 * u, 11 * u, 20.5f * u, 18.5f * u),
                    270, 180);
            path.close();
            c.drawPath(path, p);
        } else if ("list".equals(name)) {
            line(c, p, u, 9, 6, 20, 6);
            line(c, p, u, 9, 12, 20, 12);
            line(c, p, u, 9, 18, 20, 18);
            circle(c, p, u, 5, 6, 0.8f);
            circle(c, p, u, 5, 12, 0.8f);
            circle(c, p, u, 5, 18, 0.8f);
        } else if ("clock".equals(name)) {
            circle(c, p, u, 12, 12, 8.8f);
            line(c, p, u, 12, 7.5f, 12, 12);
            line(c, p, u, 12, 12, 15.5f, 14);
        } else if ("bell".equals(name)) {
            Path path = new Path();
            path.moveTo(6 * u, 16 * u);
            path.lineTo(6 * u, 11 * u);
            path.arcTo(new RectF(6 * u, 4 * u, 18 * u, 16 * u), 180, 180);
            path.lineTo(18 * u, 16 * u);
            path.lineTo(4.5f * u, 16 * u);
            path.lineTo(19.5f * u, 16 * u);
            c.drawPath(path, p);
            Path clap = new Path();
            clap.arcTo(new RectF(9.5f * u, 16.5f * u, 14.5f * u, 21 * u),
                    0, 180);
            c.drawPath(clap, p);
        } else if ("key".equals(name)) {
            circle(c, p, u, 8, 15, 4.8f);
            line(c, p, u, 11.4f, 11.6f, 20, 3);
            line(c, p, u, 16.5f, 6.5f, 19.5f, 9.5f);
            line(c, p, u, 13.8f, 9.2f, 16.2f, 11.6f);
        } else if ("refresh".equals(name)) {
            Path path = new Path();
            path.arcTo(new RectF(4.5f * u, 4.5f * u, 19.5f * u, 19.5f * u),
                    -60, 300);
            c.drawPath(path, p);
            Path head = new Path();
            head.moveTo(19.8f * u, 4.2f * u);
            head.lineTo(19.6f * u, 9 * u);
            head.lineTo(15 * u, 7.4f * u);
            c.drawPath(head, p);
        } else if ("trash".equals(name)) {
            line(c, p, u, 4, 6.5f, 20, 6.5f);
            Path body = new Path();
            body.moveTo(6 * u, 6.5f * u);
            body.lineTo(7 * u, 20 * u);
            body.lineTo(17 * u, 20 * u);
            body.lineTo(18 * u, 6.5f * u);
            c.drawPath(body, p);
            line(c, p, u, 9.5f, 6.5f, 9.5f, 4);
            line(c, p, u, 14.5f, 6.5f, 14.5f, 4);
            line(c, p, u, 9.5f, 4, 14.5f, 4);
        } else if ("moon".equals(name)) {
            Path path = new Path();
            path.arcTo(new RectF(4 * u, 3.5f * u, 20.5f * u, 20.5f * u),
                    115, 250);
            path.quadTo(13 * u, 13 * u, 19.5f * u, 5.5f * u);
            c.drawPath(path, p);
        } else if ("doc".equals(name)) {
            rrect(c, p, u, 6, 3.5f, 18, 20.5f, 2);
            line(c, p, u, 9, 8.5f, 15, 8.5f);
            line(c, p, u, 9, 12, 15, 12);
            line(c, p, u, 9, 15.5f, 13, 15.5f);
        } else if ("info".equals(name)) {
            circle(c, p, u, 12, 12, 8.8f);
            line(c, p, u, 12, 11, 12, 16.5f);
            circle(c, p, u, 12, 7.8f, 0.8f);
        } else if ("tag".equals(name)) {
            Path path = new Path();
            path.moveTo(4 * u, 4 * u);
            path.lineTo(13 * u, 4 * u);
            path.lineTo(20.5f * u, 11.5f * u);
            path.lineTo(12.5f * u, 19.5f * u);
            path.lineTo(4 * u, 11 * u);
            path.close();
            c.drawPath(path, p);
            circle(c, p, u, 8.5f, 8.5f, 1.4f);
        } else if ("phone".equals(name)) {
            rrect(c, p, u, 7, 3, 17, 21, 2.5f);
            line(c, p, u, 10.5f, 18, 13.5f, 18);
        } else if ("wifi".equals(name)) {
            Path a1 = new Path();
            a1.arcTo(new RectF(3 * u, 5 * u, 21 * u, 23 * u), 225, 90);
            c.drawPath(a1, p);
            Path a2 = new Path();
            a2.arcTo(new RectF(6.5f * u, 8.5f * u, 17.5f * u, 19.5f * u),
                    225, 90);
            c.drawPath(a2, p);
            circle(c, p, u, 12, 17.5f, 1.1f);
        } else if ("server".equals(name)) {
            rrect(c, p, u, 4, 4.5f, 20, 10.5f, 2);
            rrect(c, p, u, 4, 13.5f, 20, 19.5f, 2);
            circle(c, p, u, 7.5f, 7.5f, 0.9f);
            circle(c, p, u, 7.5f, 16.5f, 0.9f);
        } else if ("copy".equals(name)) {
            rrect(c, p, u, 8.5f, 8.5f, 20, 20, 2);
            Path path = new Path();
            path.moveTo(15.5f * u, 8.5f * u);
            path.lineTo(15.5f * u, 4 * u);
            path.lineTo(4 * u, 4 * u);
            path.lineTo(4 * u, 15.5f * u);
            path.lineTo(8.5f * u, 15.5f * u);
            c.drawPath(path, p);
        } else if ("search".equals(name)) {
            circle(c, p, u, 10.5f, 10.5f, 6.5f);
            line(c, p, u, 15.5f, 15.5f, 20.5f, 20.5f);
        } else { // dot fallback
            circle(c, p, u, 12, 12, 4);
        }
    }
}
