package dev.toolbox;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import java.util.ArrayList;
import java.util.UUID;

/** Runs under the test APK's UID and can grant read access to its own protected test provider. */
public final class ShareFixtureSender extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            Intent request = getIntent();
            String[] names = request.getStringExtra("fixture").split(",");
            boolean multiple = Intent.ACTION_SEND_MULTIPLE.equals(request.getAction());
            String mime = PickerFixtureProvider.shareMimeType(names[0]);
            ArrayList<Uri> uris = new ArrayList<>();
            for (String name : names) {
                String itemType = PickerFixtureProvider.shareMimeType(name);
                if (!mime.equals(itemType)) {
                    String family = mime.substring(0, mime.indexOf('/') + 1);
                    mime = itemType.startsWith(family) ? family + "*" : "*/*";
                }
                uris.add(DocumentsContract.buildDocumentUri("dev.toolbox.test.offline.documents", name)
                    .buildUpon().appendQueryParameter("test", UUID.randomUUID().toString()).build());
            }
            Intent send = new Intent(request.getAction())
                .setPackage("dev.toolbox")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (Intent.ACTION_VIEW.equals(send.getAction())) {
                send.setDataAndType(uris.get(0), mime);
            } else {
                send.setType(mime);
                ClipData clip = ClipData.newRawUri(names[0], uris.get(0));
                for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
                send.setClipData(clip);
                if (!request.getBooleanExtra("clipOnly", false)) {
                    if (multiple) send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                    else send.putExtra(Intent.EXTRA_STREAM, uris.get(0));
                }
            }
            if (!request.getBooleanExtra("denyRead", false)) send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(send);
        } finally {
            finish();
        }
    }
}
