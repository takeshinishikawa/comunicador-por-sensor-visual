package br.prova;
import android.app.Activity; import android.content.Intent; import android.os.*; import android.util.Log;
public class Guard extends Activity {
  @Override protected void onCreate(Bundle b){ super.onCreate(b); Log.i("PROVA","guard create saved="+(b!=null)); }
  @Override protected void onResume(){ super.onResume(); Log.i("PROVA","guard resume -> main"); startActivity(new Intent(this, Main.class)); overridePendingTransition(0,0); }
  @Override protected void onDestroy(){ Log.i("PROVA","guard destroy"); super.onDestroy(); }
}
