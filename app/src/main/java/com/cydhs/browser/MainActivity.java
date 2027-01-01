package com.cydhs.browser;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.TextView;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView tv = new TextView(this);
        tv.setText("CYdhSBrowser OK\nActivity hidup tanpa WebView");
        tv.setTextColor(Color.parseColor("#38BDF8"));
        tv.setBackgroundColor(Color.parseColor("#090D16"));
        tv.setTextSize(20f);
        tv.setGravity(Gravity.CENTER);
        setContentView(tv);
    }
}
