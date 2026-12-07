package br.alysson.ntgrego;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * Versículos de grego dos últimos 7 dias do Painel de Idiomas.
 * Uma tarefa agendada do Claude publica a lista (só referências) em
 * github.com/alyssoncamargo/nt-grego-semana; o app baixa e guarda uma cópia local.
 */
public final class WeekRefs {

    public static final String URL =
            "https://raw.githubusercontent.com/alyssoncamargo/nt-grego-semana/main/semana.json";
    private static final String FILE = "semana.json";
    private static final long REFRESH_MS = 3L * 60 * 60 * 1000;   // no máximo a cada 3 h
    private static final int MAX_AGE_DAYS = 10;                    // lista velha demais é ignorada

    private static int[][] cache;
    private static long cacheStamp = -1;

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("ntgrego", Context.MODE_PRIVATE);
    }

    /** Baixa a lista se a última tentativa tiver mais de 3 h (ou se force). Bloqueante: chamar fora da UI thread. */
    public static boolean refresh(Context ctx, boolean force) {
        long now = System.currentTimeMillis();
        SharedPreferences sp = prefs(ctx);
        if (!force && now - sp.getLong("week_try", 0) < REFRESH_MS) return false;
        sp.edit().putLong("week_try", now).apply();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(URL + "?t=" + (now / 60000)).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setUseCaches(false);
            if (c.getResponseCode() != 200) return false;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < 512_000) out.write(buf, 0, n);
            }
            String json = out.toString(StandardCharsets.UTF_8.name());
            new JSONObject(json); // valida antes de gravar
            File f = new File(ctx.getFilesDir(), FILE);
            try (FileOutputStream fo = new FileOutputStream(f)) {
                fo.write(json.getBytes(StandardCharsets.UTF_8));
            }
            sp.edit().putLong("week_ok", now).apply();
            synchronized (WeekRefs.class) { cache = null; }
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Trechos [início, fim] (índices de versículo), em ordem cronológica, sem repetidos. Vazio se não houver lista válida. */
    public static synchronized int[][] passages(Context ctx) {
        File f = new File(ctx.getFilesDir(), FILE);
        long stamp = f.exists() ? f.lastModified() : 0;
        if (cache != null && stamp == cacheStamp) return cache;
        cacheStamp = stamp;
        cache = new int[0][];
        if (!f.exists()) return cache;
        try {
            JSONObject doc = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            String upd = doc.optString("atualizado", "");
            if (!upd.isEmpty() && LocalDate.parse(upd).plusDays(MAX_AGE_DAYS).isBefore(LocalDate.now())) return cache;
            JSONObject dias = doc.getJSONObject("dias");
            TreeMap<String, JSONArray> ordered = new TreeMap<>();
            for (Iterator<String> it = dias.keys(); it.hasNext(); ) {
                String k = it.next();
                ordered.put(k, dias.getJSONArray(k));
            }
            Set<String> seen = new LinkedHashSet<>();
            List<int[]> out = new ArrayList<>();
            for (JSONArray arr : ordered.values()) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject r = arr.getJSONObject(i);
                    String b = r.getString("b");
                    int ch = r.getInt("c"), v1 = r.getInt("v1"), v2 = r.optInt("v2", v1);
                    int s = VerseRepo.indexOf(ctx, b, ch, v1);
                    int e = VerseRepo.indexOf(ctx, b, ch, v2);
                    if (s < 0) continue;
                    if (e < s) e = s;
                    if (seen.add(s + "-" + e)) out.add(new int[]{s, e});
                }
            }
            cache = out.toArray(new int[0][]);
        } catch (Exception ignored) {
            cache = new int[0][];
        }
        return cache;
    }

    /** Texto de status para a tela de aparência. */
    public static String status(Context ctx) {
        int n = passages(ctx).length;
        long ok = prefs(ctx).getLong("week_ok", 0);
        if (n == 0) {
            return ok == 0 ? "Lista do Painel ainda não baixada (precisa de internet)."
                           : "Lista do Painel vazia ou antiga; usando a lista geral.";
        }
        java.text.DateFormat df = java.text.DateFormat.getDateTimeInstance(
                java.text.DateFormat.SHORT, java.text.DateFormat.SHORT);
        return n + " trechos do Painel · baixada em " + df.format(new java.util.Date(ok));
    }

    private WeekRefs() {}
}
