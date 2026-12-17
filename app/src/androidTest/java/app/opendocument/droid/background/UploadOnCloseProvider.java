package app.opendocument.droid.background;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Hands out files the way cloud providers such as Nextcloud do: a write is "uploaded" when the
 * descriptor is closed, unless the writer closed it with an error. Paths starting with {@code
 * /ignores-truncate/} open for writing without truncating.
 *
 * <p>Java, because it runs in the test package's own process, which has no Kotlin runtime.
 */
public class UploadOnCloseProvider extends ContentProvider {

    public static final String METHOD_PUT = "put";
    public static final String METHOD_AWAIT_CLOSE = "awaitClose";
    public static final String EXTRA_BYTES = "bytes";
    public static final String EXTRA_RESULT = "result";

    public static final String UPLOADED = "uploaded";
    public static final String DISCARDED = "discarded";

    private final Map<String, String> results = new HashMap<>();
    private Handler closes;

    @Override
    public boolean onCreate() {
        HandlerThread thread = new HandlerThread("closes");
        thread.start();
        closes = new Handler(thread.getLooper());

        return true;
    }

    private File fileFor(String name) {
        File file = new File(getContext().getFilesDir(), "uploadonclose/" + name);
        file.getParentFile().mkdirs();

        return file;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        File file = fileFor(name);

        int bits = ParcelFileDescriptor.parseMode(mode);
        if (bits == ParcelFileDescriptor.MODE_READ_ONLY) {
            return ParcelFileDescriptor.open(file, bits);
        }

        if ("ignores-truncate".equals(uri.getPathSegments().get(0))) {
            bits &= ~ParcelFileDescriptor.MODE_TRUNCATE;
        }

        synchronized (results) {
            results.remove(name);
        }

        try {
            return ParcelFileDescriptor.open(
                    file,
                    bits,
                    closes,
                    error -> {
                        synchronized (results) {
                            results.put(name, error == null ? UPLOADED : DISCARDED);
                            results.notifyAll();
                        }
                    });
        } catch (IOException e) {
            throw new FileNotFoundException(e.toString());
        }
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle result = new Bundle();

        if (METHOD_PUT.equals(method)) {
            try (FileOutputStream out = new FileOutputStream(fileFor(arg))) {
                out.write(extras.getByteArray(EXTRA_BYTES));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        } else if (METHOD_AWAIT_CLOSE.equals(method)) {
            result.putString(EXTRA_RESULT, awaitClose(arg));
        }

        return result;
    }

    private String awaitClose(String name) {
        long deadline = System.currentTimeMillis() + 5000;

        synchronized (results) {
            while (results.get(name) == null) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    break;
                }

                try {
                    results.wait(left);
                } catch (InterruptedException e) {
                    break;
                }
            }

            return results.get(name);
        }
    }

    @Override
    public Cursor query(
            Uri uri, String[] projection, String selection, String[] args, String order) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return "application/octet-stream";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return 0;
    }
}
