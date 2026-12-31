namespace PetrelCapture;

/// <summary>
/// 运行日志，对应 App 的 ProbeLog：捕获、控制台、导航写入本机文件，单文件超过 2MB 滚动为 probe.1.log。
/// 数据目录：%LOCALAPPDATA%\PetrelCapture
/// </summary>
internal static class ProbeLog
{
    private const long MaxBytes = 2L * 1024 * 1024;
    private static readonly object Lock = new();

    public static readonly string DataDir = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "PetrelCapture");

    public static string LogDir => Path.Combine(DataDir, "logs");
    public static string FilePath => Path.Combine(LogDir, "probe.log");

    public static bool Recording { get; set; } = true;
    public static int Lines { get; private set; }
    public static double SizeKb { get; private set; }

    public static event Action? Changed;

    static ProbeLog()
    {
        try
        {
            var info = new FileInfo(FilePath);
            if (info.Exists)
            {
                SizeKb = info.Length / 1024.0;
                Lines = File.ReadLines(FilePath).Count();
            }
        }
        catch
        {
            // 日志统计失败不影响主流程
        }
    }

    public static void Log(string tag, string message)
    {
        if (!Recording) return;
        var line = $"{DateTime.Now:MM-dd HH:mm:ss.fff} [{tag}] " +
                   message.Replace("\r", "").Replace("\n", " ⏎ ") + "\n";
        lock (Lock)
        {
            try
            {
                Directory.CreateDirectory(LogDir);
                if (File.Exists(FilePath) && new FileInfo(FilePath).Length > MaxBytes)
                {
                    var old = Path.Combine(LogDir, "probe.1.log");
                    if (File.Exists(old)) File.Delete(old);
                    File.Move(FilePath, old);
                    Lines = 0;
                }
                File.AppendAllText(FilePath, line);
                Lines++;
                SizeKb = new FileInfo(FilePath).Length / 1024.0;
            }
            catch
            {
                // 写日志失败静默丢弃
            }
        }
        Changed?.Invoke();
    }

    public static void Clear()
    {
        lock (Lock)
        {
            try
            {
                File.Delete(FilePath);
                File.Delete(Path.Combine(LogDir, "probe.1.log"));
            }
            catch
            {
                // 忽略
            }
            Lines = 0;
            SizeKb = 0;
        }
        Changed?.Invoke();
    }
}
