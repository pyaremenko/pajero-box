package app;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

/** Shows whether the fake com.syu.ms is connected to pajero-sim. */
public class StatusActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView tv;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        SimLink.I.start();
        tv = new TextView(this);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(18);
        tv.setPadding(32, 32, 32, 32);
        setContentView(tv);
        h.post(new Runnable() {
            @Override public void run() {
                tv.setText("Fake com.syu.ms (симулятор)\n\n" + SimLink.I.status + "\nоновлень: " + SimLink.I.updates
                        + "\n\nСервіс app.ToolkitService імітує FYT IPC для CanboxDiag.");
                h.postDelayed(this, 500);
            }
        });
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
