package com.zadik47.jarviswidget;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.TextView;

/** Small explanation shown by Health Connect when requesting weight access. */
public class HealthRationaleActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView text = new TextView(this);
        text.setText("Jarvis читает вес из Health Connect, чтобы вести отдельный дневник веса.\n\nДанные не отправляются никуда, кроме вашей Станции.");
        text.setTextSize(16);
        text.setGravity(Gravity.CENTER);
        text.setPadding(48, 96, 48, 96);
        setContentView(text);
    }
}
