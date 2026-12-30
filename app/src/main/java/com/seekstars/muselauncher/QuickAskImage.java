package com.seekstars.muselauncher;

import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.OpenableColumns;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Locale;

/** A bounded, in-memory snapshot. The preview and the attachment always use the same bytes. */
final class QuickAskImage {
    static final int MAX_BYTES = 8 * 1024 * 1024;
    static final int CHUNK_BYTES = 96 * 1024;
    private static final int MAX_PIXELS = 48_000_000;
    private static final int MAX_SIDE = 16_384;

    final String name;
    final String mime;
    final Bitmap preview;
    private final byte[] bytes;

    private QuickAskImage(String name, String mime, byte[] bytes, Bitmap preview) {
        this.name = name;
        this.mime = mime;
        this.bytes = bytes;
        this.preview = preview;
    }

    int size() { return bytes.length; }

    String chunk(int index) {
        int offset = index * CHUNK_BYTES;
        return Base64.encodeToString(bytes, offset, Math.min(CHUNK_BYTES, bytes.length - offset), Base64.NO_WRAP);
    }

    static final class Source {
        final Uri uri;
        final String type;

        private Source(Uri uri, String type) {
            this.uri = uri;
            this.type = type;
        }
    }

    /** Return null only for a text-only share. An invalid attachment must never become a text send. */
    static Source source(Intent intent) {
        String type = normalize(intent.getType());
        Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        if (intent.hasExtra(Intent.EXTRA_STREAM) && stream == null) throw new IllegalArgumentException();
        ClipData clip = intent.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri == null) continue;
                if (clip.getItemCount() != 1 || (stream != null && !stream.equals(uri))) {
                    throw new IllegalArgumentException();
                }
                stream = uri;
            }
        }
        if (stream == null && !type.startsWith("image/")) return null;
        if (stream == null || !"content".equals(stream.getScheme()) || stream.getAuthority() == null
                || !stream.getEncodedAuthority().matches("[a-zA-Z0-9_.-]+") || stream.getFragment() != null
                || (BuildConfig.APPLICATION_ID + ".fileprovider").equalsIgnoreCase(stream.getAuthority())
                || (!type.equals("image/*") && extension(type) == null)) {
            throw new IllegalArgumentException();
        }
        return new Source(stream, type);
    }

    static QuickAskImage read(ContentResolver resolver, Source source, CancellationSignal signal) throws IOException {
        signal.throwIfCanceled();
        byte[] bytes;
        try (AssetFileDescriptor fd = resolver.openAssetFileDescriptor(source.uri, "r", signal)) {
            if (fd == null) throw new IOException();
            if (fd.getLength() > MAX_BYTES) throw new TooLarge();
            try (InputStream in = fd.createInputStream()) {
                signal.setOnCancelListener(() -> {
                    try { in.close(); } catch (IOException ignored) { }
                });
                bytes = readBounded(in, signal);
            } finally {
                signal.setOnCancelListener(null);
            }
        }
        signal.throwIfCanceled();
        String[] mime = new String[1];
        Bitmap preview = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes)),
                (decoder, info, ignored) -> {
                    int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                    mime[0] = normalize(info.getMimeType());
                    if (w < 1 || h < 1 || Math.max(w, h) > MAX_SIDE || (long) w * h > MAX_PIXELS
                            || extension(mime[0]) == null || !(source.type.equals("image/*") || source.type.equals(mime[0]))) {
                        throw new IllegalArgumentException();
                    }
                    decoder.setTargetSampleSize(Math.max(1, (Math.max(w, h) + 511) / 512));
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
        signal.throwIfCanceled();
        String name = null;
        try (Cursor cursor = resolver.query(source.uri, new String[]{ OpenableColumns.DISPLAY_NAME },
                null, null, null, signal)) {
            if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
        } catch (RuntimeException ignored) { /* Display names are optional. */ }
        signal.throwIfCanceled();
        return new QuickAskImage(safeName(name, mime[0]), mime[0], bytes, preview);
    }

    static byte[] readBounded(InputStream input, CancellationSignal signal) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (signal != null) signal.throwIfCanceled();
            if (count <= 0) throw new IOException();
            if (output.size() + count > MAX_BYTES) throw new TooLarge();
            output.write(buffer, 0, count);
        }
        if (output.size() == 0) throw new IOException();
        return output.toByteArray();
    }

    static final class TooLarge extends IOException { }

    private static String normalize(String mime) {
        String type = mime == null ? "" : mime.trim().toLowerCase(Locale.ROOT);
        return "image/jpg".equals(type) ? "image/jpeg" : type;
    }

    private static String extension(String mime) {
        return switch (mime) {
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            case "image/gif" -> ".gif";
            default -> null;
        };
    }

    static String safeName(String name, String mime) {
        String ext = extension(mime);
        if (ext == null) throw new IllegalArgumentException();
        if (name == null || name.length() > 96 || !name.matches("[\\p{L}\\p{N} _()-]+[.][a-zA-Z]+")) return "image" + ext;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(ext) || (ext.equals(".jpg") && lower.endsWith(".jpeg"))) return name;
        return "image" + ext;
    }
}
