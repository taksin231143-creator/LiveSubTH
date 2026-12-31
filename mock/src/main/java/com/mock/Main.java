package com.mock;
import android.app.Activity;import android.os.Bundle;import android.util.Log;import android.webkit.*;
public class Main extends Activity{
 protected void onCreate(Bundle b){super.onCreate(b);WebView w=new WebView(this);w.getSettings().setJavaScriptEnabled(true);
 w.setWebChromeClient(new WebChromeClient(){public boolean onConsoleMessage(ConsoleMessage m){Log.i("MOCKPC",m.message());return true;}});
 setContentView(w);w.loadUrl("file:///android_asset/i.html?"+getIntent().getStringExtra("q"));}}
