package dev.ionisingtuna.dailydiary;

import android.annotation.SuppressLint;
import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.media.ExifInterface;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

final class DiaryPhoto {
    private static final int MAX_EDGE = 1280;
    private static final int MAX_BYTES = 600_000;
    private DiaryPhoto() {}

    // Framework fallback only on API 26–27; ImageDecoder handles orientation from API 28.
    @SuppressLint("ExifInterface")
    static byte[] read(ContentResolver resolver, Uri uri) throws IOException {
        Bitmap bitmap;
        if (Build.VERSION.SDK_INT >= 28) {
            bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri), (decoder, info, source) -> {
                int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                double scale = Math.min(1d, (double) MAX_EDGE / Math.max(w, h));
                decoder.setTargetSize(Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)));
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
        } else {
            BitmapFactory.Options opts = new BitmapFactory.Options(); opts.inJustDecodeBounds = true;
            try (InputStream in = open(resolver, uri)) { BitmapFactory.decodeStream(in, null, opts); }
            if (opts.outWidth < 1 || opts.outHeight < 1) throw new IOException("Invalid image");
            opts.inSampleSize = 1;
            while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > MAX_EDGE * 2) opts.inSampleSize *= 2;
            opts.inJustDecodeBounds = false;
            try (InputStream in = open(resolver, uri)) { bitmap = BitmapFactory.decodeStream(in, null, opts); }
            if (bitmap == null) throw new IOException("Invalid image");
            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try (InputStream in = open(resolver, uri)) {
                orientation = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, orientation);
            } catch (IOException ignored) { /* Not every image format has EXIF. */ }
            Matrix transform = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> transform.setScale(-1, 1);
                case ExifInterface.ORIENTATION_ROTATE_180 -> transform.setRotate(180);
                case ExifInterface.ORIENTATION_FLIP_VERTICAL -> transform.setScale(1, -1);
                case ExifInterface.ORIENTATION_TRANSPOSE -> { transform.setRotate(90); transform.postScale(-1, 1); }
                case ExifInterface.ORIENTATION_ROTATE_90 -> transform.setRotate(90);
                case ExifInterface.ORIENTATION_TRANSVERSE -> { transform.setRotate(270); transform.postScale(-1, 1); }
                case ExifInterface.ORIENTATION_ROTATE_270 -> transform.setRotate(270);
                default -> { }
            }
            float scale = Math.min(1f, (float) MAX_EDGE / Math.max(bitmap.getWidth(), bitmap.getHeight()));
            transform.postScale(scale, scale);
            Bitmap oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), transform, true);
            if (oriented != bitmap) bitmap.recycle();
            bitmap = oriented;
        }
        try (ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            for (int quality = 88; quality >= 28; quality -= 12) {
                buffer.reset();
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, buffer)) throw new IOException("Cannot encode image");
                if (buffer.size() <= MAX_BYTES) return buffer.toByteArray();
            }
            throw new IOException("Image too large");
        } finally { bitmap.recycle(); }
    }

    private static InputStream open(ContentResolver resolver, Uri uri) throws IOException {
        InputStream in = resolver.openInputStream(uri);
        if (in == null) throw new IOException("Cannot open image");
        return in;
    }
}
