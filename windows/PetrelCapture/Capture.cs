using System.Globalization;
using System.Text;
using System.Text.Encodings.Web;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace PetrelCapture;

/// <summary>单条捕获记录，对应 App 的 Capture。</summary>
internal sealed class Capture
{
    public static readonly JsonSerializerOptions PrettyOptions = new()
    {
        WriteIndented = true,
        Encoder = JavaScriptEncoder.UnsafeRelaxedJsonEscaping,
    };

    private static readonly Regex SchemePrefix = new("^https?://", RegexOptions.Compiled);

    public long Id { get; init; }
    public DateTime Time { get; init; }
    public string Url { get; init; } = "";
    public string Method { get; init; } = "";
    public int Status { get; init; }
    public string Body { get; init; } = "";
    public string Headers { get; init; } = "";
    public string RespHeaders { get; init; } = "";
    public string ReqBody { get; init; } = "";

    public string ShortUrl
    {
        get
        {
            var u = SchemePrefix.Replace(Url, "");
            var q = u.IndexOf('?');
            if (q >= 0) u = u[..q];
            return u.Length > 120 ? u[..120] : u;
        }
    }

    public string SizeLabel =>
        Body.Length < 1024 ? $"{Body.Length} B" : $"{Body.Length / 1024.0:F1} KB";

    public string TimeLabel => Time.ToString("HH:mm:ss", CultureInfo.InvariantCulture);

    public bool IsJson
    {
        get
        {
            var t = Body.TrimStart();
            return t.StartsWith('{') || t.StartsWith('[');
        }
    }

    /// <summary>缩进格式化；不是 JSON 或已被截断就原样返回。</summary>
    public string Pretty()
    {
        var t = Body.Trim();
        if (t.Length == 0) return Body;
        if (t[0] != '{' && t[0] != '[') return Body;
        return PrettyJson(t);
    }

    public string PrettyHeaders() => PrettyJson(Headers);

    public string PrettyRespHeaders() => PrettyJson(RespHeaders);

    private static string PrettyJson(string raw)
    {
        var t = raw.Trim();
        if (t.Length == 0) return raw;
        try
        {
            using var doc = JsonDocument.Parse(t);
            return JsonSerializer.Serialize(doc.RootElement, PrettyOptions);
        }
        catch
        {
            return raw;
        }
    }

    /// <summary>复制到剪贴板的文本格式，与 App 的 CaptureStore.render 一致。</summary>
    public string Render(bool withMeta)
    {
        var sb = new StringBuilder();
        sb.Append("// ").Append(TimeLabel).Append("  ")
            .Append(string.IsNullOrWhiteSpace(Method) ? "?" : Method).Append("  ")
            .Append("HTTP ").Append(Status).Append("  ").Append(Url);
        if (withMeta)
        {
            if (!string.IsNullOrWhiteSpace(ReqBody)) sb.Append("\n// request: ").Append(ReqBody);
            if (!string.IsNullOrWhiteSpace(Headers)) sb.Append("\n// headers: ").Append(Headers);
            if (!string.IsNullOrWhiteSpace(RespHeaders)) sb.Append("\n// respHeaders: ").Append(RespHeaders);
        }
        sb.Append('\n').Append(Pretty());
        return sb.ToString();
    }
}
