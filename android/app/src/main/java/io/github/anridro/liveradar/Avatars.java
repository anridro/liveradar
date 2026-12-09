package io.github.anridro.liveradar;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.LruCache;

import java.io.File;
import java.io.FileOutputStream;

/** Круглые аватарки каналов: память + кэш на диске. */
public final class Avatars {
    private Avatars() { }

    static final int SIZE = 128;
    static final LruCache<String, Bitmap> MEM = new LruCache<>(80);

    static File file(Context c, String url) {
        File dir = new File(c.getCacheDir(), "avatars");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, Integer.toHexString(url.hashCode()) + ".png");
    }

    /** Только из кэша (быстро, без сети). */
    public static Bitmap cached(Context c, String url) {
        if (url == null) return null;
        Bitmap b = MEM.get(url);
        if (b != null) return b;
        File f = file(c, url);
        if (f.exists()) {
            b = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (b != null) MEM.put(url, b);
        }
        return b;
    }

    /** Из кэша или из сети (вызывать не из главного потока). */
    public static Bitmap load(Context c, String url) {
        if (url == null) return null;
        Bitmap b = cached(c, url);
        if (b != null) return b;
        try {
            byte[] data = Http.bytes(url);
            Bitmap src = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (src == null) return null;
            b = circle(src);
            try (FileOutputStream out = new FileOutputStream(file(c, url))) {
                b.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            MEM.put(url, b);
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    static Bitmap circle(Bitmap src) {
        int s = Math.min(src.getWidth(), src.getHeight());
        Bitmap sq = Bitmap.createBitmap(src, (src.getWidth() - s) / 2, (src.getHeight() - s) / 2, s, s);
        Bitmap scaled = Bitmap.createScaledBitmap(sq, SIZE, SIZE, true);
        Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        cv.drawCircle(SIZE / 2f, SIZE / 2f, SIZE / 2f, p);
        return out;
    }
}
