package dev.toolbox;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** A local, read-only SAF root installed exclusively with the instrumentation APK. */
public final class PickerFixtureProvider extends DocumentsProvider {
    private static final String ROOT_ID = "samples";
    private static final String PDF = "Picker-sample.pdf";
    private static final String PNG = "Picker-sample.png";
    private static final String SECOND_PNG = "Shared-second.png";
    // Direct-share fixtures are reachable by ID but do not appear in the picker tests' root.
    static String shareMimeType(String id) {
        if (PNG.equals(id) || SECOND_PNG.equals(id) || "Shared-quadrants.png".equals(id)) return "image/png";
        if (PDF.equals(id) || "Shared-supplement.pdf".equals(id)) return "application/pdf";
        if ("Shared-red.jpg".equals(id)) return "image/jpeg";
        if ("levels.wav".equals(id) || "Shared-short.wav".equals(id)) return "audio/wav";
        if ("levels.flac".equals(id) || "Shared-invalid.flac".equals(id)) return "audio/flac";
        if ("convert-blue.mp4".equals(id) || "Shared-chart.mp4".equals(id)) return "video/mp4";
        throw new IllegalArgumentException("Unknown fixture");
    }
    private static final String[] ROOT_COLUMNS = { Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID,
        Root.COLUMN_TITLE, Root.COLUMN_MIME_TYPES, Root.COLUMN_FLAGS };
    private static final String[] DOC_COLUMNS = { Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_FLAGS };

    @Override public boolean onCreate() { return true; }

    @Override public Cursor queryRoots(String[] projection) {
        MatrixCursor cursor = new MatrixCursor(projection == null ? ROOT_COLUMNS : projection);
        MatrixCursor.RowBuilder row = cursor.newRow();
        row.add(Root.COLUMN_ROOT_ID, ROOT_ID).add(Root.COLUMN_DOCUMENT_ID, ROOT_ID)
            .add(Root.COLUMN_TITLE, "Toolbox test files").add(Root.COLUMN_MIME_TYPES, "application/pdf\nimage/png")
            .add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY | Root.FLAG_SUPPORTS_IS_CHILD);
        return cursor;
    }

    @Override public Cursor queryDocument(String id, String[] projection) throws FileNotFoundException {
        MatrixCursor cursor = new MatrixCursor(projection == null ? DOC_COLUMNS : projection);
        addDocument(cursor, id);
        return cursor;
    }

    @Override public Cursor queryChildDocuments(String parent, String[] projection, String sortOrder) throws FileNotFoundException {
        if (!ROOT_ID.equals(parent)) throw new FileNotFoundException();
        MatrixCursor cursor = new MatrixCursor(projection == null ? DOC_COLUMNS : projection);
        addDocument(cursor, PDF);
        addDocument(cursor, PNG);
        return cursor;
    }

    @Override public boolean isChildDocument(String parent, String child) {
        return ROOT_ID.equals(parent) && (PDF.equals(child) || PNG.equals(child));
    }

    private void addDocument(MatrixCursor cursor, String id) throws FileNotFoundException {
        boolean root = ROOT_ID.equals(id);
        File file = root ? null : fixture(id);
        String type = root ? Document.MIME_TYPE_DIR : shareMimeType(id);
        cursor.newRow().add(Document.COLUMN_DOCUMENT_ID, id)
            .add(Document.COLUMN_DISPLAY_NAME, root ? "Toolbox test files" : id)
            .add(Document.COLUMN_MIME_TYPE, type).add(Document.COLUMN_SIZE, root ? null : file.length())
            .add(Document.COLUMN_FLAGS, 0);
    }

    private synchronized File fixture(String id) throws FileNotFoundException {
        try { shareMimeType(id); }
        catch (IllegalArgumentException failure) { throw new FileNotFoundException("Unknown fixture."); }
        File file = new File(getContext().getCacheDir(), id);
        if (!file.isFile()) {
            String asset = PDF.equals(id) || PNG.equals(id) ? "picker/" + id : id;
            if (SECOND_PNG.equals(id)) asset = "picker/" + PNG;
            if ("Shared-invalid.flac".equals(id)) asset = "picker/" + PNG;
            try (InputStream in = getContext().getAssets().open(asset);
                 FileOutputStream out = new FileOutputStream(file)) {
                byte[] buffer = new byte[1024];
                int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            } catch (IOException error) {
                file.delete();
                throw new FileNotFoundException(error.getMessage());
            }
        }
        return file;
    }

    @Override public ParcelFileDescriptor openDocument(String id, String mode, CancellationSignal signal)
            throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("Read-only test fixture.");
        return ParcelFileDescriptor.open(fixture(id), ParcelFileDescriptor.MODE_READ_ONLY);
    }
}
