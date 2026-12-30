package app.opendocument.droid.background;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Hands out files the way cloud providers such as Nextcloud do: a write is "uploaded" when the
 * descriptor is closed, unless the writer closed it with an error. Paths starting with {@code
 * /ignores-truncate/} open for writing without truncating, and those starting with {@code
 * /refuses-write/} do not open for writing at all.
 *
 * <p>Java, because it runs in the test package's own process, which has no Kotlin runtime.
 */
public class UploadOnCloseProvider extends ContentProvider {

    public static final String METHOD_PUT = "put";
    public static final String METHOD_AWAIT_CLOSE = "awaitClose";

    /** Answers how often a file was opened for reading. */
    public static final String METHOD_READS = "reads";

    /** Grants the app under test read and write on a file, as a document picker does. */
    public static final String METHOD_GRANT = "grant";

    public static final String EXTRA_PACKAGE = "package";
    public static final String EXTRA_BYTES = "bytes";
    public static final String EXTRA_RESULT = "result";

    public static final String UPLOADED = "uploaded";
    public static final String DISCARDED = "discarded";

    private static final Map<String, String> results = new HashMap<>();
    private static final AtomicInteger reads = new AtomicInteger();
    private Handler closes;

    @Override
    public boolean onCreate() {
        HandlerThread thread = new HandlerThread("closes");
        thread.start();
        closes = new Handler(thread.getLooper());

        return true;
    }

    private static File fileFor(android.content.Context context, String name) {
        File file = new File(context.getFilesDir(), "uploadonclose/" + name);
        file.getParentFile().mkdirs();

        return file;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        File file = fileFor(getContext(), name);

        int bits = ParcelFileDescriptor.parseMode(mode);
        if (bits == ParcelFileDescriptor.MODE_READ_ONLY) {
            reads.incrementAndGet();
            return ParcelFileDescriptor.open(file, bits);
        }

        if ("refuses-write".equals(uri.getPathSegments().get(0))) {
            throw new FileNotFoundException("read-only: " + uri);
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
    public Cursor query(
            Uri uri, String[] projection, String selection, String[] args, String order) {
        File file = fileFor(getContext(), uri.getLastPathSegment());
        MatrixCursor cursor =
                new MatrixCursor(
                        new String[] {
                            OpenableColumns.DISPLAY_NAME,
                            OpenableColumns.SIZE,
                            DocumentsContract.Document.COLUMN_LAST_MODIFIED
                        });
        cursor.addRow(new Object[] {file.getName(), file.length(), file.lastModified()});

        return cursor;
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

    /**
     * Sets files up, grants them and reports their closes. The files themselves need a grant, so
     * this takes the calls a test makes without one.
     */
    public static class Control extends ContentProvider {

        @Override
        public boolean onCreate() {
            return true;
        }

        @Override
        public Bundle call(String method, String arg, Bundle extras) {
            Bundle result = new Bundle();

            if (METHOD_PUT.equals(method)) {
                try (FileOutputStream out = new FileOutputStream(fileFor(getContext(), arg))) {
                    out.write(extras.getByteArray(EXTRA_BYTES));
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            } else if (METHOD_GRANT.equals(method)) {
                getContext()
                        .grantUriPermission(
                                extras.getString(EXTRA_PACKAGE),
                                Uri.parse(arg),
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } else if (METHOD_READS.equals(method)) {
                result.putInt(EXTRA_RESULT, reads.get());
            } else if (METHOD_AWAIT_CLOSE.equals(method)) {
                result.putString(EXTRA_RESULT, awaitClose(arg));
            }

            return result;
        }

        private static String awaitClose(String name) {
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
            return null;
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
}
