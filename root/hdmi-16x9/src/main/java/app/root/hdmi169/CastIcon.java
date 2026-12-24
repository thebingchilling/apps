package app.root.hdmi169;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

final class CastIcon {
    private CastIcon() {
    }

    // Drawn, because modules carry no image files: a screen outline with waves in its lower left corner.
    static Bitmap draw(int size, int color) {
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.scale(size / 24f, size / 24f);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2);
        Path screen = new Path();
        screen.moveTo(2, 8);
        screen.lineTo(2, 5);
        screen.quadTo(2, 4, 3, 4);
        screen.lineTo(21, 4);
        screen.quadTo(22, 4, 22, 5);
        screen.lineTo(22, 19);
        screen.quadTo(22, 20, 21, 20);
        screen.lineTo(14, 20);
        canvas.drawPath(screen, paint);
        canvas.drawArc(-7, 12, 9, 28, -90, 90, false, paint);
        canvas.drawArc(-3, 16, 5, 24, -90, 90, false, paint);
        return bitmap;
    }
}
