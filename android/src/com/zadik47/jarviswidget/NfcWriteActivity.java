package com.zadik47.jarviswidget;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.Ndef;
import android.nfc.tech.NdefFormatable;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;

/** Lets the user write jarvis://command?text=... onto an NFC tag. */
public class NfcWriteActivity extends Activity {
    private NfcAdapter adapter;
    private PendingIntent pendingIntent;
    private EditText commandInput;
    private TextView status;
    private boolean waiting;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_nfc_write);
        commandInput = findViewById(R.id.nfc_command_input);
        status = findViewById(R.id.nfc_write_status);
        Button writeButton = findViewById(R.id.nfc_write_button);
        adapter = NfcAdapter.getDefaultAdapter(this);
        if (adapter == null) {
            status.setText("На этом телефоне нет NFC.");
            writeButton.setEnabled(false);
            return;
        }
        writeButton.setOnClickListener(v -> {
            if (commandInput.getText().toString().trim().isEmpty()) {
                Toast.makeText(this, "Введи команду", Toast.LENGTH_SHORT).show();
                return;
            }
            waiting = true;
            status.setText("Готово к записи. Приложи NFC-метку к телефону.");
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter != null) {
            Intent intent = new Intent(this, getClass()).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            pendingIntent = PendingIntent.getActivity(this, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            adapter.enableForegroundDispatch(this, pendingIntent, null, null);
        }
    }

    @Override
    protected void onPause() {
        if (adapter != null) adapter.disableForegroundDispatch(this);
        super.onPause();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!waiting) return;
        Tag tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG);
        if (tag == null) return;
        String command = commandInput.getText().toString().trim();
        String uri = "jarvis://command?text=" + UriEncode.value(command);
        NdefMessage message = new NdefMessage(new NdefRecord[]{
                NdefRecord.createUri(uri)
        });
        try {
            Ndef ndef = Ndef.get(tag);
            if (ndef != null) {
                if (!ndef.isWritable()) throw new Exception("Метка защищена от записи");
                ndef.connect();
                ndef.writeNdefMessage(message);
                ndef.close();
            } else {
                NdefFormatable formatable = NdefFormatable.get(tag);
                if (formatable == null) throw new Exception("Метка не поддерживает NDEF");
                formatable.connect();
                formatable.format(message);
                formatable.close();
            }
            waiting = false;
            status.setText("Записано: " + command + "\nТеперь можно приложить метку и проверить.");
            commandInput.setText("");
            Toast.makeText(this, "NFC-метка записана", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            String messageText = e.getMessage();
            if (messageText == null || messageText.isEmpty()) messageText = e.getClass().getSimpleName();
            status.setText("Ошибка записи: " + messageText);
        }
    }

    static class UriEncode {
        static String value(String value) {
            try {
                return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8.name())
                        .replace("+", "%20");
            } catch (Exception e) {
                return value;
            }
        }
    }
}
