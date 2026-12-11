package dev.toolbox;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import java.util.UUID;

/** Runs under the test APK's UID and can grant read access to its own protected test provider. */
public final class ShareFixtureSender extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            Intent request = getIntent();
            String name = request.getStringExtra("fixture");
            String mime = PickerFixtureProvider.shareMimeType(name);
            Uri uri = DocumentsContract.buildDocumentUri("dev.toolbox.test.offline.documents", name)
                .buildUpon().appendQueryParameter("test", UUID.randomUUID().toString()).build();
            boolean view = Intent.ACTION_VIEW.equals(request.getAction());
            Intent send = new Intent(view ? Intent.ACTION_VIEW : Intent.ACTION_SEND)
                .setPackage("dev.toolbox")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (view) {
                send.setDataAndType(uri, mime);
            } else {
                send.setType(mime);
                send.setClipData(ClipData.newRawUri(name, uri));
                if (!request.getBooleanExtra("clipOnly", false)) send.putExtra(Intent.EXTRA_STREAM, uri);
            }
            if (!request.getBooleanExtra("denyRead", false)) send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(send);
        } finally {
            finish();
        }
    }
}
