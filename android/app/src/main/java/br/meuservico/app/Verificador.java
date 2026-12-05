package br.meuservico.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import androidx.annotation.NonNull;
import androidx.work.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Confere a planilha em segundo plano (de hora em hora; só baixa quando a escala pode ter mudado) e avisa. */
public class Verificador extends Worker {
  public Verificador(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }
  static final String CANAL = "escala";

  static SharedPreferences sp(Context c) { return c.getSharedPreferences("ms", Context.MODE_PRIVATE); }

  public static void agendar(Context c) {
    Constraints k = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
    PeriodicWorkRequest p = new PeriodicWorkRequest.Builder(Verificador.class, 1, TimeUnit.HOURS).setConstraints(k).build();
    WorkManager.getInstance(c).enqueueUniquePeriodicWork("escala", ExistingPeriodicWorkPolicy.KEEP, p);
  }
  public static void limpar(Context c) {
    sp(c).edit().clear().commit();
    WorkManager.getInstance(c).cancelUniqueWork("escala");
  }

  static String baixar(String u) {
    try {
      HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
      h.setConnectTimeout(20000); h.setReadTimeout(40000); h.setUseCaches(false);
      if (h.getResponseCode() != 200) return null;
      try (InputStream in = h.getInputStream()) { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[16384]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n); return o.toString("UTF-8"); }
    } catch (Exception e) { return null; }
  }
  static String hoje(int d) { Calendar c = Calendar.getInstance(); c.add(Calendar.DAY_OF_MONTH, d); return String.format(Locale.ROOT, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH)); }
  static String dataBr(String k) {
    try { Calendar c = Calendar.getInstance(); c.clear(); c.set(Integer.parseInt(k.substring(0, 4)), Integer.parseInt(k.substring(5, 7)) - 1, Integer.parseInt(k.substring(8, 10)), 12, 0);
      String[] s = {"domingo","segunda","terça","quarta","quinta","sexta","sábado"}; return s[c.get(Calendar.DAY_OF_WEEK) - 1] + ", " + k.substring(8, 10) + "/" + k.substring(5, 7); } catch (Exception e) { return k; }
  }
  static int minutos(String hhmm) { try { String[] p = hhmm.split(":"); return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]); } catch (Exception e) { return -1; } }

  @NonNull @Override public Result doWork() {
    Context c = getApplicationContext(); SharedPreferences p = sp(c);
    String cs = p.getString("cfg", null); if (cs == null) return Result.success();
    try {
      JSONObject cfg = new JSONObject(cs); long agora = System.currentTimeMillis();
      // desligar remoto
      if (agora - p.getLong("ctlTs", 0) > 6 * 3600000L && cfg.has("ctl")) {
        String ctl = baixar(cfg.getString("ctl") + "?t=" + agora); p.edit().putLong("ctlTs", agora).apply();
        if (ctl != null) { try { if (!new JSONObject(ctl).optBoolean("on", true)) { limpar(c); return Result.success(); } } catch (Exception e) {} }
      }
      // só baixa a planilha se passou de 3 h ou de um horário de atualização da escala (8h, 11h, 16h)
      long lido = p.getLong("lido", 0); boolean precisa = agora - lido > 3 * 3600000L;
      Calendar k = Calendar.getInstance();
      for (int m : new int[]{8 * 60 + 15, 11 * 60 + 15, 16 * 60 + 15}) { Calendar x = Calendar.getInstance(); x.set(Calendar.HOUR_OF_DAY, m / 60); x.set(Calendar.MINUTE, m % 60); x.set(Calendar.SECOND, 0); if (x.getTimeInMillis() <= agora && lido < x.getTimeInMillis()) precisa = true; }
      JSONObject av = cfg.optJSONObject("av"); if (av == null) av = new JSONObject();
      Set<String> red = new HashSet<>(); JSONArray ra = cfg.optJSONArray("red"); if (ra != null) for (int i = 0; i < ra.length(); i++) red.add(ra.getString(i));
      JSONObject trocas = cfg.optJSONObject("trocas"); if (trocas == null) trocas = new JSONObject();
      String t = hoje(0);
      if (precisa) {
        String id = cfg.getString("id"), aba = cfg.getString("aba");
        String u = "https://docs.google.com/spreadsheets/d/" + id + "/gviz/tq?tqx=out:csv&headers=0&sheet=" + URLEncoder.encode(aba, "UTF-8").replace("+", "%20") + "&t=" + agora;
        String csv = baixar(u);
        if (csv != null && !csv.substring(0, Math.min(300, csv.length())).toLowerCase().contains("<html")) {
          String pg = cfg.getString("pg"), nome = cfg.getString("nome");
          JSONObject cur = mapa(Escala.servicos(csv, pg, nome, Calendar.getInstance()), t);
          String ps = p.getString("snap", null);
          // promoção: um serviço meu sumiu e, no mesmo dia, está o mesmo nome com posto/graduação acima
          String novo = ps == null ? null : promovido(csv, new JSONObject(ps), cur, pg, nome, t);
          if (novo != null) {
            cfg.put("pg", novo); p.edit().putString("cfg", cfg.toString()).apply();
            cur = mapa(Escala.servicos(csv, novo, nome, Calendar.getInstance()), t);
            avisar(c, "🎖 Parabéns pela promoção!", "Parabéns pela promoção a " + novo + "! O app já passou a acompanhar você como " + novo + " " + nome + ".");
          } else if (ps != null) comparar(c, new JSONObject(ps), cur, t, red, av, trocas);
          p.edit().putString("snap", cur.toString()).putLong("lido", agora).apply();
        }
      }
      lembretes(c, p, t, red, av, trocas);
    } catch (Exception e) { /* tenta na próxima */ }
    return Result.success();
  }

  static final String[] POSTOS = {"3º Sgt","2º Sgt","1º Sgt","S Ten","Asp","2º Ten","1º Ten","Cap","Maj","TC","Cel","Gen"};
  static JSONObject mapa(List<Escala.Sv> L, String t) throws Exception {
    JSONObject cur = new JSONObject(); for (Escala.Sv v : L) if (v.k.compareTo(t) >= 0) cur.put(v.k, v.l + "|" + (v.out ? 1 : 0) + "|" + v.mk); return cur;
  }
  static String promovido(String csv, JSONObject prev, JSONObject cur, String pg, String nome, String t) throws Exception {
    int r0 = -1; String n0 = Escala.nz(pg).equals("st") ? "s ten" : Escala.nz(pg).equals("ten cel") ? "tc" : Escala.nz(pg);
    for (int i = 0; i < POSTOS.length; i++) if (Escala.nz(POSTOS[i]).equals(n0)) r0 = i;
    if (r0 < 0) return null;
    List<String> sumiu = new ArrayList<>(); Iterator<String> it = prev.keys();
    while (it.hasNext()) { String k = it.next(); if (k.compareTo(t) >= 0 && !cur.has(k) && !prev.getString(k).split("\\|", -1)[1].equals("1")) sumiu.add(k); }
    if (sumiu.isEmpty()) return null;
    for (int r = r0 + 1; r <= Math.min(r0 + 2, POSTOS.length - 1); r++) {
      List<Escala.Sv> L = Escala.servicos(csv, POSTOS[r], nome, Calendar.getInstance());
      for (Escala.Sv v : L) if (sumiu.contains(v.k)) return POSTOS[r];
    }
    return null;
  }
  static String corTxt(String k, Set<String> red) {
    Calendar c = Calendar.getInstance(); c.clear(); c.set(Integer.parseInt(k.substring(0, 4)), Integer.parseInt(k.substring(5, 7)) - 1, Integer.parseInt(k.substring(8, 10)), 12, 0);
    int w = c.get(Calendar.DAY_OF_WEEK); return (red.contains(k) || w == Calendar.SATURDAY || w == Calendar.SUNDAY) ? " (escala vermelha)" : " (escala preta)";
  }
  void comparar(Context c, JSONObject prev, JSONObject cur, String t, Set<String> red, JSONObject av, JSONObject trocas) throws Exception {
    boolean aE = av.optInt("entrou", 1) == 1, aM = av.optInt("mudou", 1) == 1, aT = av.optInt("troca", 1) == 1;
    Iterator<String> it = cur.keys();
    while (it.hasNext()) {
      String k = it.next(); String[] cv = cur.getString(k).split("\\|", -1); boolean out = "1".equals(cv[1]);
      String pv = prev.optString(k, null); String[] pa = pv == null ? null : pv.split("\\|", -1); boolean pout = pa != null && "1".equals(pa[1]);
      if (!out && (pa == null || pout)) { if (aE) avisar(c, "📅 Você está na escala", (Escala.AZUL.equals(cv[2]) ? "Você foi puxado de serviço: " : "Você está na previsão: ") + cv[0] + ", " + dataBr(k) + corTxt(k, red) + ". Confirme no Boletim Interno."); }
      else if (out && pa != null && !pout) { if (aT) avisar(c, "🔄 Troca de serviço", (Escala.VERMELHO.equals(cv[2]) ? "Você consta como impedido em " + dataBr(k) : "Seu serviço de " + dataBr(k) + " foi trocado") + ". Confirme no Boletim Interno."); }
      else if (pa != null && !out && !pa[0].equals(cv[0])) { if (aM) avisar(c, "Mudança na escala", "Seu serviço de " + dataBr(k) + " mudou: agora " + cv[0] + ". Confirme no Boletim Interno."); }
    }
    Iterator<String> ip = prev.keys();
    while (ip.hasNext()) {
      String k = ip.next(); if (k.compareTo(t) < 0 || cur.has(k)) continue; String[] pa = prev.getString(k).split("\\|", -1);
      if (!"1".equals(pa[1])) { if (trocas.has(k) && aT) avisar(c, "🔄 Troca de serviço", "Seu serviço de " + dataBr(k) + " foi trocado. Confirme no Boletim Interno."); else if (aM) avisar(c, "Mudança na escala", "Seu serviço de " + dataBr(k) + " saiu da previsão. Confirme no Boletim Interno."); }
    }
  }
  void lembretes(Context c, SharedPreferences p, String t, Set<String> red, JSONObject av, JSONObject trocas) throws Exception {
    String ss = p.getString("snap", null); if (ss == null) return; JSONObject s = new JSONObject(ss);
    Calendar n = Calendar.getInstance(); int min = n.get(Calendar.HOUR_OF_DAY) * 60 + n.get(Calendar.MINUTE);
    int vesp = minutos(av.optString("vesp", "18:00")), dia = minutos(av.optString("dia", "06:30"));
    String am = hoje(1); SharedPreferences.Editor e = p.edit();
    if (s.has(am) && !s.getString(am).split("\\|", -1)[1].equals("1") && vesp >= 0 && min >= vesp && !p.getBoolean("v" + am, false)) {
      avisar(c, "Amanhã você está de serviço", s.getString(am).split("\\|", -1)[0] + corTxt(am, red) + ". Previsão — confirme no Boletim Interno."); e.putBoolean("v" + am, true);
    }
    if (s.has(t) && !s.getString(t).split("\\|", -1)[1].equals("1") && dia >= 0 && min >= dia && min < 14 * 60 && !p.getBoolean("d" + t, false)) {
      avisar(c, "Hoje você está de serviço", s.getString(t).split("\\|", -1)[0] + corTxt(t, red) + ". Previsão — confirme no Boletim Interno."); e.putBoolean("d" + t, true);
    }
    Iterator<String> it = trocas.keys();
    while (it.hasNext()) {
      String k = it.next(); if (!"sai".equals(trocas.optString(k))) continue;
      if ((k.equals(t) || k.equals(am) || k.equals(hoje(2))) && s.has(k) && !s.getString(k).split("\\|", -1)[1].equals("1") && !p.getBoolean("t" + k, false)) {
        avisar(c, "⏳ Troca ainda não apareceu", "Sua troca de " + dataBr(k) + " ainda não aparece na escala. Confirme no Boletim Interno."); e.putBoolean("t" + k, true);
      }
    }
    e.apply();
  }

  static void canal(Context c) {
    if (Build.VERSION.SDK_INT >= 26) {
      NotificationChannel ch = new NotificationChannel(CANAL, "Escala de serviço", NotificationManager.IMPORTANCE_HIGH);
      ch.setDescription("Avisos da previsão da escala"); c.getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }
  }
  public static void avisar(Context c, String tit, String txt) {
    canal(c);
    Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    PendingIntent pi = PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CANAL) : new Notification.Builder(c);
    b.setSmallIcon(R.drawable.ic_notif).setContentTitle(tit).setContentText(txt).setStyle(new Notification.BigTextStyle().bigText(txt))
     .setAutoCancel(true).setContentIntent(pi).setVisibility(Notification.VISIBILITY_PRIVATE);
    if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
    try { c.getSystemService(NotificationManager.class).notify((int) (System.currentTimeMillis() % 100000), b.build()); } catch (Exception e) {}
  }
}
