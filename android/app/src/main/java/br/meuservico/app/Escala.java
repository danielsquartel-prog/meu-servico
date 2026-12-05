package br.meuservico.app;

import java.text.Normalizer;
import java.util.*;

/** Leitor da planilha da escala (mesma lógica do app web), sem dependência do Android. */
public class Escala {
  static final String[] MESES = {"janeiro","fevereiro","marco","abril","maio","junho","julho","agosto","setembro","outubro","novembro","dezembro"};
  static final Map<String,Integer> DIAS = new HashMap<>();
  static { DIAS.put("domingo",0); DIAS.put("2a feira",1); DIAS.put("3a feira",2); DIAS.put("4a feira",3); DIAS.put("5a feira",4); DIAS.put("6a feira",5); DIAS.put("sabado",6); }
  static final String AMARELO = "🟡", LARANJA = "🟠", VERMELHO = "🔴", AZUL = "🔵", VERDE = "🟢";

  /** um serviço da pessoa: data (yyyy-mm-dd), função, fora (substituído/impedido), marca */
  public static class Sv { public String k, l, mk; public boolean out; public String chave() { return l + "|" + (out ? 1 : 0) + "|" + mk; } }

  public static String nz(String s) {
    if (s == null) return "";
    s = s.replace('°', 'º');
    s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    return s.replace("º", "a").replace("ª", "a").replaceAll("\\s+", " ").trim();
  }
  static String semEmoji(String s) { return s.replaceAll("[\\x{1F300}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{FE0F}]", ""); }

  public static List<List<String>> csv(String t) {
    List<List<String>> R = new ArrayList<>(); List<String> row = new ArrayList<>(); StringBuilder f = new StringBuilder(); boolean q = false;
    for (int i = 0; i < t.length(); i++) {
      char c = t.charAt(i);
      if (q) { if (c == '"') { if (i + 1 < t.length() && t.charAt(i + 1) == '"') { f.append('"'); i++; } else q = false; } else f.append(c); }
      else if (c == '"') q = true;
      else if (c == ',') { row.add(f.toString()); f.setLength(0); }
      else if (c == '\n') { row.add(f.toString()); R.add(row); row = new ArrayList<>(); f.setLength(0); }
      else if (c != '\r') f.append(c);
    }
    if (f.length() > 0 || !row.isEmpty()) { row.add(f.toString()); R.add(row); }
    return R;
  }
  static String cel(List<List<String>> R, int r, int c) { if (r < 0 || r >= R.size()) return ""; List<String> x = R.get(r); return c < x.size() ? x.get(c) : ""; }
  static int mes(String s) { String n = nz(s); for (int i = 0; i < 12; i++) if (MESES[i].equals(n)) return i; return -1; }
  static int conta(List<String> r, java.util.function.Predicate<String> p) { int n = 0; for (String x : r) if (p.test(x)) n++; return n; }

  /** procura todos os serviços de "pg nome" (ex.: "Cap TARDIN") na planilha */
  public static List<Sv> servicos(String texto, String pg, String nome, Calendar agora) {
    List<List<String>> R = csv(texto);
    int mRow = -1, wRow = -1, dRow = -1;
    for (int i = 0; i < R.size(); i++) {
      List<String> r = R.get(i);
      if (mRow < 0 && conta(r, x -> mes(x) >= 0) > 5) mRow = i;
      if (wRow < 0 && conta(r, x -> DIAS.containsKey(nz(x))) > 5) wRow = i;
      if (dRow < 0 && mRow >= 0 && wRow >= 0 && i > Math.max(mRow, wRow) && conta(r, x -> x.trim().matches("^\\d{1,2}\\s*[ºo]?$")) > 5) dRow = i;
    }
    List<Sv> out = new ArrayList<>();
    if (mRow < 0 || wRow < 0) return out;
    int lc = -1;
    for (int i = wRow + 1; i < R.size() && lc < 0; i++) for (int k = 0; k < Math.min(40, R.get(i).size()); k++) if (nz(R.get(i).get(k)).startsWith("oficial de dia")) { lc = k; break; }
    if (lc < 0) return out;
    List<int[]> lr = new ArrayList<>(); List<String> lt = new ArrayList<>();
    for (int i = wRow + 1; i < R.size(); i++) {
      String t = cel(R, i, lc).trim(); if (t.isEmpty()) continue;
      if (t.toLowerCase().startsWith("legenda")) break;
      if (t.length() > 3 && t.matches(".*[A-Za-zÀ-ú]{3}.*")) { lr.add(new int[]{i}); lt.add(t); }
    }
    int W = Math.max(R.get(mRow).size(), R.get(wRow).size());
    List<Integer> st = new ArrayList<>();
    for (int c = 0; c < W; c++) if (mes(cel(R, mRow, c)) >= 0 && DIAS.containsKey(nz(cel(R, wRow, c)))) st.add(c);
    String alvo = nz(pg + " " + nome);
    Calendar last = null; int ano = agora.get(Calendar.YEAR);
    for (int si = 0; si < st.size(); si++) {
      int c = st.get(si), end = si < st.size() - 1 ? st.get(si + 1) : Math.min(c + 4, W);
      int mi = mes(cel(R, mRow, c)); int wd = DIAS.get(nz(cel(R, wRow, c)));
      int dd = -1;
      if (dRow >= 0) for (int k = c; k < end && dd < 0; k++) { String v = cel(R, dRow, k).replaceAll("\\D", ""); if (!v.isEmpty()) { try { int x = Integer.parseInt(v); if (x > 0) dd = x; } catch (Exception e) {} } }
      Calendar date = null;
      List<Calendar> cands = new ArrayList<>();
      if (dd > 0) for (int o = -1; o <= 1; o++) { Calendar x = Calendar.getInstance(); x.clear(); x.set(ano + o, mi, dd, 12, 0); if (x.get(Calendar.MONTH) == mi && x.get(Calendar.DAY_OF_WEEK) - 1 == wd) cands.add(x); }
      if (last != null) {
        Calendar nx = (Calendar) last.clone(); nx.add(Calendar.DAY_OF_MONTH, 1);
        Calendar best = null; for (Calendar x : cands) if (x.after(last) && (best == null || x.before(best))) best = x;
        if (best != null && best.getTimeInMillis() - last.getTimeInMillis() < 40L * 86400000L) date = best;
        else if (nx.get(Calendar.MONTH) == mi && nx.get(Calendar.DAY_OF_WEEK) - 1 == wd) date = nx;
      } else if (!cands.isEmpty()) {
        date = cands.get(0); for (Calendar x : cands) if (Math.abs(x.getTimeInMillis() - agora.getTimeInMillis()) < Math.abs(date.getTimeInMillis() - agora.getTimeInMillis())) date = x;
      }
      if (date == null) continue;
      last = date;
      String k = String.format(Locale.ROOT, "%04d-%02d-%02d", date.get(Calendar.YEAR), date.get(Calendar.MONTH) + 1, date.get(Calendar.DAY_OF_MONTH));
      for (int li = 0; li < lr.size(); li++) {
        int r0 = lr.get(li)[0], rEnd = Math.min(li < lr.size() - 1 ? lr.get(li + 1)[0] : r0 + 3, r0 + 3);
        for (int r = r0; r < rEnd; r++) {
          String mk = ""; boolean achou = false;
          for (int j = c; j < end; j++) {
            String s = cel(R, r, j); if (s.isEmpty()) continue;
            for (String m : new String[]{AMARELO, LARANJA, VERMELHO, AZUL, VERDE}) if (s.contains(m) && mk.isEmpty()) mk = m;
            for (String linha : semEmoji(s).split("\n")) { String n = nz(linha); if (n.equals(alvo) || n.startsWith(alvo + " -")) achou = true; }
          }
          if (achou) { Sv v = new Sv(); v.k = k; v.l = lt.get(li); v.mk = mk; v.out = mk.equals(AMARELO) || mk.equals(LARANJA) || mk.equals(VERMELHO); out.add(v); }
        }
      }
    }
    return out;
  }
}
