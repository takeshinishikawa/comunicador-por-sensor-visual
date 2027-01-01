package br.prova;
import android.app.Activity; import android.content.Intent; import android.os.*; import android.util.Log; import android.widget.TextView;
public class Main extends Activity {
  @Override protected void onCreate(Bundle b){ super.onCreate(b); TextView t=new TextView(this); t.setText("main"); setContentView(t);
    Log.i("PROVA","main create pid="+android.os.Process.myPid()+" saved="+(b!=null)); }
  @Override protected void onResume(){ super.onResume(); Log.i("PROVA","main resume pid="+android.os.Process.myPid()); }
  @Override protected void onNewIntent(Intent i){ super.onNewIntent(i); String c=i.getStringExtra("c"); if(c==null) return;
    if(c.equals("quiet")) Thread.setDefaultUncaughtExceptionHandler((t,e)->{ Log.i("PROVA","handler kills"); android.os.Process.killProcess(android.os.Process.myPid()); });
    new Handler(Looper.getMainLooper()).postDelayed(()->{ Log.i("PROVA","crash "+c); throw new RuntimeException("x"); }, 1500); }
  @Override public void onBackPressed(){ Log.i("PROVA","back"); finishAffinity(); }
}
