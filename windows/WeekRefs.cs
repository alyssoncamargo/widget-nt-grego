using System.IO;
using System.Net.Http;
using System.Text.Json;

namespace NTGrego;

/// <summary>
/// Versículos de grego dos últimos 7 dias do Painel de Idiomas (mesma lista do Android).
/// Uma tarefa agendada do Claude publica só as referências em github.com/alyssoncamargo/nt-grego-semana.
/// </summary>
public static class WeekRefs
{
    public const string Url = "https://raw.githubusercontent.com/alyssoncamargo/nt-grego-semana/main/semana.json";
    static readonly string FilePath = Path.Combine(Settings.Dir, "semana.json");
    static readonly TimeSpan RefreshEvery = TimeSpan.FromHours(3);
    const int MaxAgeDays = 10;
    static readonly HttpClient http = new() { Timeout = TimeSpan.FromSeconds(15) };

    static int[][] cache;
    static DateTime cacheStamp;

    /// <summary>Baixa a lista se a última tentativa tiver mais de 3 h (ou se force). Retorna true se baixou.</summary>
    public static async Task<bool> RefreshAsync(bool force = false)
    {
        var st = Settings.Current;
        if (!force && DateTime.Now - st.WeekLastTry < RefreshEvery) return false;
        st.WeekLastTry = DateTime.Now;
        st.Save();
        try
        {
            var json = await http.GetStringAsync($"{Url}?t={DateTime.UtcNow.Ticks / TimeSpan.TicksPerMinute}");
            using (JsonDocument.Parse(json)) { } // valida antes de gravar
            Directory.CreateDirectory(Settings.Dir);
            await File.WriteAllTextAsync(FilePath, json);
            st.WeekLastOk = DateTime.Now;
            st.Save();
            cache = null;
            return true;
        }
        catch { return false; }
    }

    /// <summary>Trechos [início, fim] em ordem cronológica, sem repetidos. Vazio se não houver lista válida.</summary>
    public static int[][] Passages()
    {
        var stamp = File.Exists(FilePath) ? File.GetLastWriteTimeUtc(FilePath) : DateTime.MinValue;
        if (cache != null && stamp == cacheStamp) return cache;
        cacheStamp = stamp;
        cache = Array.Empty<int[]>();
        if (stamp == DateTime.MinValue) return cache;
        try
        {
            using var doc = JsonDocument.Parse(File.ReadAllText(FilePath));
            var root = doc.RootElement;
            if (root.TryGetProperty("atualizado", out var upd) &&
                DateOnly.TryParse(upd.GetString(), out var d) &&
                d.AddDays(MaxAgeDays) < DateOnly.FromDateTime(DateTime.Now))
                return cache;
            var seen = new HashSet<(int, int)>();
            var list = new List<int[]>();
            foreach (var day in root.GetProperty("dias").EnumerateObject().OrderBy(p => p.Name, StringComparer.Ordinal))
            {
                foreach (var r in day.Value.EnumerateArray())
                {
                    string b = r.GetProperty("b").GetString();
                    int c = r.GetProperty("c").GetInt32();
                    int v1 = r.GetProperty("v1").GetInt32();
                    int v2 = r.TryGetProperty("v2", out var e) ? e.GetInt32() : v1;
                    int s = Data.IndexOf(b, c, v1), en = Data.IndexOf(b, c, v2);
                    if (s < 0) continue;
                    if (en < s) en = s;
                    if (seen.Add((s, en))) list.Add(new[] { s, en });
                }
            }
            cache = list.ToArray();
        }
        catch { cache = Array.Empty<int[]>(); }
        return cache;
    }

    public static string Status()
    {
        int n = Passages().Length;
        var ok = Settings.Current.WeekLastOk;
        if (n == 0)
            return ok == default ? "Lista do Painel ainda não baixada (precisa de internet)."
                                 : "Lista do Painel vazia ou antiga; usando a lista geral.";
        return $"{n} trechos do Painel · baixada em {ok:dd/MM HH:mm}";
    }
}
