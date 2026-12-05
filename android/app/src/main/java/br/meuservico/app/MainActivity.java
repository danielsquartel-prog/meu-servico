package br.meuservico.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.provider.Settings;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {
  static final String HOME = "https://danielsquartel-prog.github.io/meu-servico/";
  static final String HOST = "danielsquartel-prog.github.io";
  WebView web;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    // bloqueia print e gravação de tela e esconde o conteúdo na lista de apps recentes
    getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
    web = new WebView(this);
    setContentView(web);
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setDatabaseEnabled(true);
    s.setAllowFileAccess(false);
    s.setUserAgentString(s.getUserAgentString() + " MeuServicoAPK/1");
    web.addJavascriptInterface(new Ponte(), "MSAPK");
    web.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
        Uri u = r.getUrl();
        if ("https".equals(u.getScheme()) && HOST.equals(u.getHost()) && u.getPath() != null && u.getPath().startsWith("/meu-servico")) return false;
        abrirFora(u.toString()); return true;
      }
    });
    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
      requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
    if (Verificador.sp(this).getString("cfg", null) != null) Verificador.agendar(this);
    if (b != null) web.restoreState(b); else web.loadUrl(HOME);
  }

  void abrirFora(String url) {
    try { Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url)); i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i); }
    catch (Exception e) { Toast.makeText(this, "Não foi possível abrir", Toast.LENGTH_SHORT).show(); }
  }

  /** ponte com o app web */
  class Ponte {
    /** recebe do app o que conferir em segundo plano (fica só no armazenamento privado do app) */
    @JavascriptInterface public void config(String json) {
      Verificador.sp(MainActivity.this).edit().putString("cfg", json).apply();
      Verificador.agendar(MainActivity.this);
    }
    /** baixa a planilha em .xlsx (para ler as cores dos dias); só aceita o Google Planilhas */
    @JavascriptInterface public void baixarB64(String url, String cb) {
      if (!url.startsWith("https://docs.google.com/spreadsheets/") || !cb.matches("^__b\\d+$")) return;
      new Thread(() -> {
        String res = null, err = null;
        try {
          HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection(); h.setConnectTimeout(20000); h.setReadTimeout(60000);
          if (h.getResponseCode() != 200) throw new Exception("HTTP " + h.getResponseCode());
          try (InputStream in = h.getInputStream()) { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] bb = new byte[65536]; int n; while ((n = in.read(bb)) > 0) o.write(bb, 0, n); res = Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP); }
        } catch (Exception e) { err = "falha"; }
        final String js = res != null ? "window['" + cb + "']('" + res + "')" : "window['" + cb + "'](null,'" + err + "')";
        runOnUiThread(() -> web.evaluateJavascript(js, null));
      }).start();
    }
    @JavascriptInterface public void agenda(String tit, String desc, double ini, double fim) {
      runOnUiThread(() -> {
        try {
          Intent i = new Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, tit).putExtra(CalendarContract.Events.DESCRIPTION, desc)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, (long) ini).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, (long) fim);
          startActivity(i);
        } catch (Exception e) { Toast.makeText(MainActivity.this, "Nenhum app de agenda encontrado", Toast.LENGTH_LONG).show(); }
      });
    }
    @JavascriptInterface public void notificar(String tit, String txt) { Verificador.avisar(MainActivity.this, tit, txt); }
    @JavascriptInterface public void bateria() {
      runOnUiThread(() -> { try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (Exception e) { try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (Exception x) {} } });
    }
    @JavascriptInterface public void limpar() {
      Verificador.limpar(MainActivity.this);
      runOnUiThread(() -> { try { web.clearCache(true); } catch (Exception e) {} });
    }
  }

  @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); web.saveState(o); }
  @Override public void onBackPressed() {
    web.evaluateJavascript("(function(){try{var d=document.querySelector('dialog[open]');if(d){closeSheet();return 1}if(typeof tab!=='undefined'&&tab!=='inicio'){irTab('inicio');return 1}}catch(e){}return 0})()",
      r -> { if (!"1".equals(r)) MainActivity.super.onBackPressed(); });
  }
}
