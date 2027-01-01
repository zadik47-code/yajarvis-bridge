package com.zadik47.jarviswidget;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.os.Bundle;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Reads NDEF tags with jarvis://... or jarvis:... and runs the command in the bridge. */
public class NfcActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String command = parseCommand(getIntent());
        if (command == null || command.trim().isEmpty()) {
            Toast.makeText(this, "На метке нет команды jarvis://...", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        Intent bridge = new Intent(this, BridgeActivity.class);
        bridge.putExtra(BridgeActivity.EXTRA_NFC_COMMAND, command.trim());
        bridge.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(bridge);
        finish();
    }

    private String parseCommand(Intent intent) {
        if (intent == null) return "";
        Uri data = intent.getData();
        if (data != null && "jarvis".equalsIgnoreCase(data.getScheme())) return fromUri(data);

        android.os.Parcelable[] raw = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES);
        if (raw == null) return "";
        for (android.os.Parcelable item : raw) {
            if (!(item instanceof NdefMessage)) continue;
            for (NdefRecord record : ((NdefMessage) item).getRecords()) {
                if (Arrays.equals(record.getType(), NdefRecord.RTD_URI)) {
                    Uri uri = record.toUri();
                    if (uri != null && "jarvis".equalsIgnoreCase(uri.getScheme())) return fromUri(uri);
                } else if (Arrays.equals(record.getType(), NdefRecord.RTD_TEXT)) {
                    String text = textRecord(record);
                    if (text.toLowerCase(java.util.Locale.ROOT).startsWith("jarvis:")) {
                        return text.substring(7).trim();
                    }
                }
            }
        }
        return "";
    }

    private String fromUri(Uri uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(java.util.Locale.ROOT);
        if ("status".equals(host)) return "статус";
        if ("sleep".equals(host) || "rain".equals(host)) return "включи дождь на 30 минут";
        if ("command".equals(host) || "cmd".equals(host)) {
            String text = uri.getQueryParameter("text");
            if (text != null && !text.trim().isEmpty()) return text;
            String path = uri.getPath();
            if (path != null) return Uri.decode(path.replaceFirst("^/+", "")).trim();
        }
        return "";
    }

    private String textRecord(NdefRecord record) {
        byte[] payload = record.getPayload();
        if (payload == null || payload.length == 0) return "";
        int languageLength = payload[0] & 0x3f;
        int start = 1 + languageLength;
        if (start >= payload.length) return "";
        return new String(payload, start, payload.length - start, StandardCharsets.UTF_8);
    }
}
