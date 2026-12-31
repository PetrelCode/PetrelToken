using System.Text.Encodings.Web;
using System.Text.Json;

namespace PetrelCapture;

/// <summary>捕获仓库：内存持有、同 URL 只留最新一份、上限 200 条、支持导出 JSON。</summary>
internal sealed class CaptureStore
{
    private const int MaxItems = 200;
    private readonly List<Capture> _items = new();
    private long _seq;

    public IReadOnlyList<Capture> Items => _items;

    public event Action? Changed;

    public void Add(string url, string method, int status, string headers, string respHeaders, string reqBody, string body)
    {
        if (string.IsNullOrWhiteSpace(url)) return;

        var existing = _items.FindIndex(c => c.Url == url);
        if (existing >= 0) _items.RemoveAt(existing);

        var capture = new Capture
        {
            Id = ++_seq,
            Time = DateTime.Now,
            Url = url,
            Method = method,
            Status = status,
            Headers = headers,
            RespHeaders = respHeaders,
            ReqBody = reqBody,
            Body = body,
        };
        _items.Insert(0, capture);
        while (_items.Count > MaxItems) _items.RemoveAt(_items.Count - 1);

        ProbeLog.Log(
            "CAP",
            $"{(string.IsNullOrWhiteSpace(method) ? "?" : method)} {status} {Clip(url, 300)} " +
            $"req={Clip(reqBody.Replace("\n", " "), 1000)} " +
            (string.IsNullOrWhiteSpace(respHeaders) ? "" : $"rh={Clip(respHeaders, 300)} ") +
            $"resp={Clip(body, 4000)}");
        Changed?.Invoke();
    }

    public void Clear()
    {
        _items.Clear();
        Changed?.Invoke();
    }

    public void Export(string path)
    {
        var payload = new
        {
            exportedAt = DateTime.Now.ToString("yyyyMMdd-HHmmss"),
            count = _items.Count,
            captures = _items
                .OrderBy(c => c.Time)
                .Select(c => new
                {
                    ts = new DateTimeOffset(c.Time).ToUnixTimeMilliseconds(),
                    method = c.Method,
                    status = c.Status,
                    url = c.Url,
                    reqBody = c.ReqBody,
                    headers = c.Headers,
                    respHeaders = c.RespHeaders,
                    body = c.Body,
                })
                .ToArray(),
        };
        var options = new JsonSerializerOptions
        {
            WriteIndented = true,
            Encoder = JavaScriptEncoder.UnsafeRelaxedJsonEscaping,
        };
        File.WriteAllText(path, JsonSerializer.Serialize(payload, options));
    }

    private static string Clip(string s, int max) => s.Length > max ? s[..max] : s;
}
