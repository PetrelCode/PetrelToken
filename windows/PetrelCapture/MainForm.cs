using System.Diagnostics;
using System.Drawing;
using System.Text;
using System.Text.Json;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace PetrelCapture;

/// <summary>
/// Windows 版「登录捕获」，移植自 App 的探针页：
/// 内置 WebView2 打开目标站点，document-start 注入 HookScript，通过 WebMessage 回传 fetch/XHR，
/// 右侧展示捕获列表与详情，支持复制、导出 JSON、复制 Cookie 与本机日志。
/// </summary>
internal sealed class MainForm : Form
{
    private const string DefaultUrl = "https://www.trae.cn/dashboard";

    /// <summary>
    /// 只接受这些站点的回传，App 的 ProbeWebView 白名单 + 豆包统一登录页：
    /// Trae 未登录时会跳到 accounts.doubao.com 走 SSO，登录接口需要放行。
    /// </summary>
    private static readonly string[] TrustedDomains =
    {
        "codebuddy.cn", "workbuddy.cn", "trae.cn", "trae.ai", "trae.com.cn",
        "doubao.com", "doubao.cn",
    };

    private static readonly string[] CookieUris =
    {
        "https://www.trae.cn/", "https://api.trae.cn/",
        "https://www.trae.ai/", "https://api.trae.ai/",
    };

    private const string DetailHint =
        "在列表中选择一条捕获查看请求与响应。\r\n\r\n" +
        "· 采集默认抓取关键接口（含登录 / 鉴权路径），勾选「全部请求」可抓页面所有 fetch/XHR。\r\n" +
        "· 默认对 authorization / token / cookie 等请求头脱敏；取消「敏感头脱敏」可记录原文。\r\n" +
        "· 浏览器 Cookie 属于 HttpOnly 时页面脚本读不到，用「复制 Cookie」获取当前 trae.cn 登录态。";

    private readonly CaptureStore _store = new();
    private readonly WebView2 _webView = new();
    private readonly TextBox _address = new();
    private readonly CheckBox _chkCapture = new();
    private readonly CheckBox _chkAll = new();
    private readonly CheckBox _chkRedact = new();
    private readonly CheckBox _chkLog = new();
    private readonly ListView _list = new();
    private readonly TextBox _detail = new();
    private readonly Label _lblCount = new();
    private readonly ToolStripStatusLabel _statusLabel = new();
    private readonly ToolStripStatusLabel _logLabel = new();
    private readonly System.Windows.Forms.Timer _hintTimer = new() { Interval = 5000 };
    private readonly SemaphoreSlim _optsLock = new(1, 1);
    private SplitContainer? _split;
    private CoreWebView2? _core;
    private string? _optsScriptId;
    private bool _suppressSelect;

    public MainForm()
    {
        Text = "PetrelToken · 登录捕获（Trae）";
        Width = 1440;
        Height = 900;
        MinimumSize = new Size(1080, 680);
        StartPosition = FormStartPosition.CenterScreen;
        Font = new Font("Microsoft YaHei UI", 9F);
        BackColor = Color.White;

        BuildLayout();
        WireEvents();

        _store.Changed += RefreshCaptures;
        ProbeLog.Changed += UpdateLogLabel;
        _hintTimer.Tick += (_, _) =>
        {
            _hintTimer.Stop();
            _statusLabel.Text = "就绪";
        };

        Shown += async (_, _) =>
        {
            if (_split != null)
            {
                var distance = Math.Clamp((int)(_split.Width * 0.62), 520, Math.Max(520, _split.Width - 380));
                _split.SplitterDistance = distance;
                _split.Panel1MinSize = 520;
                _split.Panel2MinSize = 380;
            }
            UpdateLogLabel();
            await InitWebViewAsync();
        };
        FormClosed += (_, _) =>
        {
            try { _webView.Dispose(); } catch { /* 忽略释放异常 */ }
        };
    }

    /* ---------- 界面 ---------- */

    private void BuildLayout()
    {
        var root = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            ColumnCount = 1,
            RowCount = 3,
            Margin = new Padding(0),
            Padding = new Padding(0),
        };
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        root.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));

        root.Controls.Add(BuildToolbar(), 0, 0);
        root.Controls.Add(BuildSplit(), 0, 1);
        root.Controls.Add(BuildStatus(), 0, 2);
        Controls.Add(root);
    }

    private Control BuildToolbar()
    {
        var bar = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            AutoSize = true,
            ColumnCount = 1,
            RowCount = 2,
            Padding = new Padding(10, 8, 10, 8),
            BackColor = Color.White,
            Margin = new Padding(0),
        };
        bar.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        bar.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        bar.RowStyles.Add(new RowStyle(SizeType.AutoSize));

        // 第一行：地址栏 + 操作按钮
        var row1 = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            AutoSize = true,
            ColumnCount = 5,
            RowCount = 1,
            Margin = new Padding(0),
        };
        row1.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        for (var i = 0; i < 4; i++) row1.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));

        _address.Dock = DockStyle.Fill;
        _address.Text = DefaultUrl;
        _address.Margin = new Padding(0, 4, 8, 0);

        var btnGo = MakeButton("前往");
        var btnRefresh = MakeButton("刷新");
        var btnCopyCookie = MakeButton("复制 Cookie");
        var btnClearCookie = MakeButton("清除 Cookie");
        btnGo.Click += (_, _) => NavigateTo(_address.Text);
        btnRefresh.Click += (_, _) => _webView.CoreWebView2?.Reload();
        btnCopyCookie.Click += async (_, _) => await CopyCookiesAsync();
        btnClearCookie.Click += (_, _) => ClearCookies();

        row1.Controls.Add(_address, 0, 0);
        row1.Controls.Add(btnGo, 1, 0);
        row1.Controls.Add(btnRefresh, 2, 0);
        row1.Controls.Add(btnCopyCookie, 3, 0);
        row1.Controls.Add(btnClearCookie, 4, 0);

        // 第二行：采集选项与日志
        var row2 = new FlowLayoutPanel
        {
            Dock = DockStyle.Fill,
            AutoSize = true,
            WrapContents = false,
            Margin = new Padding(0, 10, 0, 0),
            Padding = new Padding(0),
        };

        _chkCapture.Text = "采集";
        _chkCapture.Checked = true;
        _chkCapture.AutoSize = true;
        _chkCapture.Margin = new Padding(0, 6, 14, 0);

        _chkAll.Text = "全部请求";
        _chkAll.AutoSize = true;
        _chkAll.Margin = new Padding(0, 6, 14, 0);

        _chkRedact.Text = "敏感头脱敏";
        _chkRedact.Checked = true;
        _chkRedact.AutoSize = true;
        _chkRedact.Margin = new Padding(0, 6, 14, 0);

        _chkLog.Text = "记录日志";
        _chkLog.Checked = ProbeLog.Recording;
        _chkLog.AutoSize = true;
        _chkLog.Margin = new Padding(0, 6, 14, 0);

        var btnOpenLog = MakeButton("打开日志");
        btnOpenLog.Margin = new Padding(0, 0, 6, 0);
        btnOpenLog.Click += (_, _) => OpenLogFolder();

        var tip = new ToolTip();
        tip.SetToolTip(_chkCapture, "在页面 document-start 注入采集脚本，抓取 fetch / XMLHttpRequest");
        tip.SetToolTip(_chkAll, "不按关键词过滤，抓取页面全部 fetch / XMLHttpRequest 请求");
        tip.SetToolTip(_chkRedact, "authorization / token / cookie / sign 等请求头只记录长度与前缀");
        tip.SetToolTip(_chkLog, "捕获、控制台、导航与操作写入本机 probe.log");

        row2.Controls.AddRange(new Control[]
        {
            _chkCapture, _chkAll, _chkRedact, _chkLog, btnOpenLog,
        });

        bar.Controls.Add(row1, 0, 0);
        bar.Controls.Add(row2, 0, 1);
        return bar;
    }

    private Control BuildSplit()
    {
        var split = new SplitContainer
        {
            Dock = DockStyle.Fill,
            Orientation = Orientation.Vertical,
            SplitterWidth = 5,
            BackColor = Color.FromArgb(0xE5, 0xE0, 0xD5),
        };
        _split = split;

        _webView.Dock = DockStyle.Fill;
        split.Panel1.Controls.Add(_webView);
        split.Panel2.Controls.Add(BuildCapturePanel());
        return split;
    }

    private Control BuildCapturePanel()
    {
        var panel = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            ColumnCount = 1,
            RowCount = 4,
            BackColor = Color.White,
            Margin = new Padding(0),
            Padding = new Padding(0),
        };
        panel.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        panel.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        panel.RowStyles.Add(new RowStyle(SizeType.Percent, 38));
        panel.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        panel.RowStyles.Add(new RowStyle(SizeType.Percent, 62));

        // 顶部：计数 + 批量操作
        var header = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            AutoSize = true,
            ColumnCount = 2,
            RowCount = 1,
            Padding = new Padding(10, 8, 8, 6),
            Margin = new Padding(0),
        };
        header.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        header.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));

        _lblCount.Text = "已捕获 0 条";
        _lblCount.AutoSize = true;
        _lblCount.Anchor = AnchorStyles.Left;
        _lblCount.Font = new Font(Font, FontStyle.Bold);

        var actions = new FlowLayoutPanel
        {
            AutoSize = true,
            WrapContents = false,
            Margin = new Padding(0),
        };
        var btnCopyAll = MakeButton("复制全部");
        var btnExport = MakeButton("导出");
        var btnClear = MakeButton("清空");
        btnClear.Margin = new Padding(0);
        btnCopyAll.Click += (_, _) => CopyAll();
        btnExport.Click += (_, _) => ExportCaptures();
        btnClear.Click += (_, _) =>
        {
            if (_store.Items.Count == 0) return;
            _store.Clear();
            ProbeLog.Log("UI", "清空捕获列表");
            Note("已清空捕获");
        };
        actions.Controls.AddRange(new Control[] { btnCopyAll, btnExport, btnClear });

        header.Controls.Add(_lblCount, 0, 0);
        header.Controls.Add(actions, 1, 0);

        // 捕获列表
        _list.Dock = DockStyle.Fill;
        _list.View = View.Details;
        _list.FullRowSelect = true;
        _list.HideSelection = false;
        _list.MultiSelect = false;
        _list.HeaderStyle = ColumnHeaderStyle.Nonclickable;
        _list.BorderStyle = BorderStyle.FixedSingle;
        _list.Margin = new Padding(8, 0, 8, 0);
        _list.Columns.Add("时间", 70);
        _list.Columns.Add("方法", 52);
        _list.Columns.Add("状态", 46);
        _list.Columns.Add("大小", 62);
        _list.Columns.Add("接口", 280);

        // 详情标题 + 复制选中
        var detailHeader = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            AutoSize = true,
            ColumnCount = 2,
            RowCount = 1,
            Padding = new Padding(10, 8, 8, 4),
            Margin = new Padding(0),
        };
        detailHeader.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        detailHeader.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));

        var detailTitle = new Label
        {
            Text = "详情",
            AutoSize = true,
            Anchor = AnchorStyles.Left,
            ForeColor = Color.FromArgb(0x6B, 0x72, 0x80),
        };
        var btnCopySelected = MakeButton("复制选中");
        btnCopySelected.Margin = new Padding(0);
        btnCopySelected.Click += (_, _) => CopySelected();
        detailHeader.Controls.Add(detailTitle, 0, 0);
        detailHeader.Controls.Add(btnCopySelected, 1, 0);

        _detail.Dock = DockStyle.Fill;
        _detail.Multiline = true;
        _detail.ReadOnly = true;
        _detail.WordWrap = false;
        _detail.ScrollBars = ScrollBars.Both;
        _detail.Font = new Font("Consolas", 9F);
        _detail.BackColor = Color.FromArgb(0xFB, 0xFA, 0xF6);
        _detail.BorderStyle = BorderStyle.FixedSingle;
        _detail.Margin = new Padding(8, 0, 8, 8);
        _detail.Text = DetailHint;

        panel.Controls.Add(header, 0, 0);
        panel.Controls.Add(_list, 0, 1);
        panel.Controls.Add(detailHeader, 0, 2);
        panel.Controls.Add(_detail, 0, 3);
        return panel;
    }

    private Control BuildStatus()
    {
        var strip = new StatusStrip
        {
            Dock = DockStyle.Fill,
            SizingGrip = false,
            BackColor = Color.White,
        };
        _statusLabel.Text = "就绪";
        _statusLabel.Spring = true;
        _statusLabel.TextAlign = ContentAlignment.MiddleLeft;
        _logLabel.Text = "";
        strip.Items.Add(_statusLabel);
        strip.Items.Add(_logLabel);
        return strip;
    }

    private static Button MakeButton(string text) => new()
    {
        Text = text,
        AutoSize = true,
        MinimumSize = new Size(64, 30),
        Margin = new Padding(0, 0, 6, 0),
        FlatStyle = FlatStyle.System,
    };

    private void WireEvents()
    {
        _address.KeyDown += (_, e) =>
        {
            if (e.KeyCode != Keys.Enter) return;
            e.SuppressKeyPress = true;
            NavigateTo(_address.Text);
        };

        _chkCapture.CheckedChanged += async (_, _) =>
        {
            ProbeLog.Log("SYS", "采集" + (_chkCapture.Checked ? "开启" : "关闭"));
            await ApplyOptionsAsync();
        };
        _chkAll.CheckedChanged += async (_, _) =>
        {
            ProbeLog.Log("SYS", "全部请求" + (_chkAll.Checked ? "开启" : "关闭"));
            await ApplyOptionsAsync();
        };
        _chkRedact.CheckedChanged += async (_, _) =>
        {
            ProbeLog.Log("SYS", "敏感头脱敏" + (_chkRedact.Checked ? "开启" : "关闭"));
            await ApplyOptionsAsync();
        };
        _chkLog.CheckedChanged += (_, _) =>
        {
            if (!_chkLog.Checked) ProbeLog.Log("SYS", "停止记录日志");
            ProbeLog.Recording = _chkLog.Checked;
            if (_chkLog.Checked) ProbeLog.Log("SYS", "开始记录日志 " + ProbeLog.FilePath);
            UpdateLogLabel();
        };

        _list.SelectedIndexChanged += (_, _) =>
        {
            if (!_suppressSelect) ShowDetail();
        };
    }

    /* ---------- WebView2 ---------- */

    private async Task InitWebViewAsync()
    {
        try
        {
            var userDataFolder = Path.Combine(ProbeLog.DataDir, "WebView2");
            var extraArgs = Environment.GetEnvironmentVariable("PETREL_WEBVIEW_ARGS");
            var options = string.IsNullOrWhiteSpace(extraArgs)
                ? null
                : new CoreWebView2EnvironmentOptions(extraArgs);
            var env = await CoreWebView2Environment.CreateAsync(null, userDataFolder, options);
            await _webView.EnsureCoreWebView2Async(env);

            var core = _webView.CoreWebView2;
            _core = core;
            core.Settings.AreDevToolsEnabled = true;
            core.Settings.IsStatusBarEnabled = false;
            core.Settings.AreDefaultContextMenusEnabled = true;
            core.Settings.IsZoomControlEnabled = true;

            core.WebMessageReceived += OnWebMessage;
            // WebView2 的顶层 WebMessageReceived 收不到 iframe 的消息，
            // 而 Trae 登录页的手机号/短信表单在 accounts.doubao.com 的 iframe 里发起请求，
            // 必须给每个 CoreWebView2Frame 单独挂 WebMessageReceived。
            core.FrameCreated += OnFrameCreated;
            core.NavigationStarting += (_, e) => ProbeLog.Log("NAV", e.Uri);
            core.NavigationCompleted += (_, e) =>
                ProbeLog.Log("PAGE", $"{core.Source} ok={e.IsSuccess}");
            core.SourceChanged += (_, _) =>
            {
                if (!_address.Focused) _address.Text = core.Source;
            };

            _optsScriptId = await core.AddScriptToExecuteOnDocumentCreatedAsync(
                HookScript.BuildOpts(_chkCapture.Checked, _chkAll.Checked, _chkRedact.Checked));
            await core.AddScriptToExecuteOnDocumentCreatedAsync(HookScript.Script);

            ProbeLog.Log("SYS", $"WebView2 就绪 {core.Environment.BrowserVersionString}");
            core.Navigate(DefaultUrl);
        }
        catch (Exception ex)
        {
            ProbeLog.Log("SYS", "WebView2 初始化失败: " + ex.Message);
            MessageBox.Show(
                this,
                "WebView2 初始化失败：" + ex.Message +
                "\r\n\r\n请安装 Microsoft Edge WebView2 Runtime 后重试。",
                "PetrelToken 登录捕获",
                MessageBoxButtons.OK,
                MessageBoxIcon.Error);
        }
    }

    private async Task ApplyOptionsAsync()
    {
        var core = _core;
        if (core == null) return;
        var script = HookScript.BuildOpts(_chkCapture.Checked, _chkAll.Checked, _chkRedact.Checked);
        await _optsLock.WaitAsync();
        try
        {
            if (_optsScriptId != null)
            {
                core.RemoveScriptToExecuteOnDocumentCreated(_optsScriptId);
                _optsScriptId = null;
            }
            _optsScriptId = await core.AddScriptToExecuteOnDocumentCreatedAsync(script);
            await core.ExecuteScriptAsync(script);
        }
        catch (Exception ex)
        {
            ProbeLog.Log("SYS", "更新采集选项失败: " + ex.Message);
        }
        finally
        {
            _optsLock.Release();
        }
    }

    private void OnFrameCreated(object? sender, CoreWebView2FrameCreatedEventArgs e)
    {
        AttachFrame(e.Frame);
    }

    /// <summary>给 iframe 挂上桥消息监听，并递归处理嵌套 iframe。</summary>
    private void AttachFrame(CoreWebView2Frame frame)
    {
        try
        {
            frame.WebMessageReceived += OnWebMessage;
            frame.FrameCreated += OnFrameCreated;
            ProbeLog.Log("SYS", $"iframe 挂载: {frame.Name}");
        }
        catch (Exception ex)
        {
            ProbeLog.Log("SYS", "iframe 挂载失败: " + ex.Message);
        }
    }

    private void OnWebMessage(object? sender, CoreWebView2WebMessageReceivedEventArgs e)
    {
        try
        {
            var source = e.Source;
            if (!Uri.TryCreate(source, UriKind.Absolute, out var srcUri) || !IsTrustedHost(srcUri.Host))
            {
                ProbeLog.Log("SYS", "丢弃不可信来源的消息: " + source);
                return;
            }

            using var doc = JsonDocument.Parse(e.WebMessageAsJson);
            var root = doc.RootElement;
            if (root.ValueKind != JsonValueKind.Object) return;

            string GetStr(string name) =>
                root.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.String
                    ? v.GetString() ?? ""
                    : "";

            var status = 0;
            if (root.TryGetProperty("status", out var sv) &&
                sv.ValueKind == JsonValueKind.Number && sv.TryGetInt32(out var st))
            {
                status = st;
            }

            var headers = "";
            if (root.TryGetProperty("headers", out var hv))
            {
                headers = hv.ValueKind == JsonValueKind.String ? hv.GetString() ?? "" : hv.GetRawText();
            }

            var respHeaders = "";
            if (root.TryGetProperty("respHeaders", out var rhv))
            {
                respHeaders = rhv.ValueKind == JsonValueKind.String ? rhv.GetString() ?? "" : rhv.GetRawText();
            }

            _store.Add(GetStr("url"), GetStr("method"), status, headers, respHeaders, GetStr("reqBody"), GetStr("body"));
        }
        catch (Exception ex)
        {
            ProbeLog.Log("SYS", "解析桥消息失败: " + ex.Message);
        }
    }

    private static bool IsTrustedHost(string host)
    {
        if (string.IsNullOrEmpty(host)) return false;
        foreach (var domain in TrustedDomains)
        {
            if (host.Equals(domain, StringComparison.OrdinalIgnoreCase) ||
                host.EndsWith("." + domain, StringComparison.OrdinalIgnoreCase))
            {
                return true;
            }
        }
        return false;
    }

    private void NavigateTo(string input)
    {
        var text = input.Trim();
        if (text.Length == 0) return;
        if (!text.Contains("://")) text = "https://" + text;
        if (!Uri.TryCreate(text, UriKind.Absolute, out var uri) ||
            (uri.Scheme != Uri.UriSchemeHttp && uri.Scheme != Uri.UriSchemeHttps))
        {
            Note("只支持 http / https 地址");
            return;
        }
        if (_core == null)
        {
            Note("页面还在初始化，请稍候");
            return;
        }
        ProbeLog.Log("NAV", "打开 " + uri);
        _core.Navigate(uri.ToString());
    }

    /* ---------- Cookie ---------- */

    private async Task CopyCookiesAsync()
    {
        var core = _core;
        if (core == null)
        {
            Note("页面还没加载好");
            return;
        }
        try
        {
            var seen = new HashSet<string>(StringComparer.Ordinal);
            var parts = new List<string>();
            foreach (var uri in CookieUris)
            {
                var cookies = await core.CookieManager.GetCookiesAsync(uri);
                foreach (var c in cookies)
                {
                    if (seen.Add(c.Name)) parts.Add($"{c.Name}={c.Value}");
                }
            }
            if (parts.Count == 0)
            {
                Note("没有可复制的 Cookie：先在页面里登录 trae.cn");
                return;
            }
            var text = string.Join("; ", parts);
            Clipboard.SetText(text);
            Note($"已复制 {parts.Count} 个 Cookie（{text.Length} 字符）");
        }
        catch (Exception ex)
        {
            Note("复制 Cookie 失败：" + ex.Message);
        }
    }

    private void ClearCookies()
    {
        var core = _core;
        if (core == null)
        {
            Note("页面还没加载好");
            return;
        }
        var answer = MessageBox.Show(
            this,
            "将清除本程序内置浏览器里的全部 Cookie 与登录态，用于重新走一遍登录流程。继续？",
            "清除登录态",
            MessageBoxButtons.OKCancel,
            MessageBoxIcon.Question);
        if (answer != DialogResult.OK) return;
        core.CookieManager.DeleteAllCookies();
        ProbeLog.Log("SYS", "已清除 Cookie");
        core.Reload();
        Note("已清除 Cookie，正在重新加载");
    }

    /* ---------- 捕获列表与详情 ---------- */

    private void RefreshCaptures()
    {
        _suppressSelect = true;
        long? selectedId = _list.SelectedItems.Count > 0 && _list.SelectedItems[0].Tag is Capture sc
            ? sc.Id
            : null;

        _list.BeginUpdate();
        _list.Items.Clear();
        foreach (var c in _store.Items)
        {
            var item = new ListViewItem(c.TimeLabel) { Tag = c };
            item.SubItems.Add(string.IsNullOrWhiteSpace(c.Method) ? "?" : c.Method);
            item.SubItems.Add(c.Status.ToString());
            item.SubItems.Add(c.SizeLabel);
            item.SubItems.Add(c.ShortUrl);
            _list.Items.Add(item);
            if (selectedId == c.Id) item.Selected = true;
        }
        _list.EndUpdate();

        _lblCount.Text = $"已捕获 {_store.Items.Count} 条";
        _suppressSelect = false;
        ShowDetail();
    }

    private void ShowDetail()
    {
        var c = _list.SelectedItems.Count > 0 ? _list.SelectedItems[0].Tag as Capture : null;
        if (c == null)
        {
            _detail.Text = DetailHint;
            return;
        }

        var sb = new StringBuilder();
        sb.Append(string.IsNullOrWhiteSpace(c.Method) ? "?" : c.Method)
            .Append("  HTTP ").Append(c.Status).Append(" · ").Append(c.SizeLabel).Append('\n');
        sb.Append(c.Url).Append('\n');
        if (!string.IsNullOrWhiteSpace(c.ReqBody))
        {
            sb.Append("\n[request]\n").Append(c.ReqBody).Append('\n');
        }
        if (!string.IsNullOrWhiteSpace(c.Headers) && c.Headers != "{}")
        {
            sb.Append("\n[headers]\n").Append(c.PrettyHeaders()).Append('\n');
        }
        if (!string.IsNullOrWhiteSpace(c.RespHeaders) && c.RespHeaders != "{}")
        {
            sb.Append("\n[response headers]\n").Append(c.PrettyRespHeaders()).Append('\n');
        }
        sb.Append("\n[response]\n").Append(c.Pretty());
        _detail.Text = sb.ToString().Replace("\r\n", "\n").Replace("\n", "\r\n");
        _detail.SelectionStart = 0;
        _detail.SelectionLength = 0;
    }

    private void CopySelected()
    {
        if (_list.SelectedItems.Count == 0 || _list.SelectedItems[0].Tag is not Capture c)
        {
            Note("先在列表里选中一条捕获");
            return;
        }
        CopyToClipboard(c.Render(true), "已复制选中捕获");
    }

    private void CopyAll()
    {
        if (_store.Items.Count == 0)
        {
            Note("还没有捕获到任何数据");
            return;
        }
        var text = string.Join(
            "\n\n========== 8< ==========\n\n",
            _store.Items.OrderBy(c => c.Time).Select(c => c.Render(true)));
        CopyToClipboard(text, $"已复制 {_store.Items.Count} 条（{text.Length} 字符）");
    }

    private void CopyToClipboard(string text, string okMessage)
    {
        try
        {
            Clipboard.SetText(text);
            Note(okMessage);
        }
        catch (Exception ex)
        {
            Note("复制失败：" + ex.Message);
        }
    }

    private void ExportCaptures()
    {
        if (_store.Items.Count == 0)
        {
            Note("还没有捕获到任何数据");
            return;
        }
        using var dlg = new SaveFileDialog
        {
            Title = "导出捕获结果",
            Filter = "JSON 文件 (*.json)|*.json|所有文件 (*.*)|*.*",
            FileName = $"petrel-capture-{DateTime.Now:yyyyMMdd-HHmmss}.json",
            InitialDirectory = Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments),
            OverwritePrompt = true,
        };
        if (dlg.ShowDialog(this) != DialogResult.OK) return;
        try
        {
            _store.Export(dlg.FileName);
            ProbeLog.Log("SYS", $"已导出 {_store.Items.Count} 条到 {dlg.FileName}");
            Note($"已导出 {_store.Items.Count} 条到 {dlg.FileName}");
        }
        catch (Exception ex)
        {
            Note("导出失败：" + ex.Message);
        }
    }

    /* ---------- 日志与提示 ---------- */

    private void OpenLogFolder()
    {
        try
        {
            Directory.CreateDirectory(ProbeLog.LogDir);
            var args = File.Exists(ProbeLog.FilePath)
                ? $"/select,\"{ProbeLog.FilePath}\""
                : $"\"{ProbeLog.LogDir}\"";
            Process.Start(new ProcessStartInfo("explorer.exe", args) { UseShellExecute = true });
        }
        catch (Exception ex)
        {
            Note("打开日志目录失败：" + ex.Message);
        }
    }

    private void UpdateLogLabel()
    {
        if (InvokeRequired)
        {
            BeginInvoke(new Action(UpdateLogLabel));
            return;
        }
        _logLabel.Text = ProbeLog.Recording
            ? $"日志 {ProbeLog.Lines} 行 · {ProbeLog.SizeKb:F1} KB"
            : "日志未记录";
    }

    private void Note(string message)
    {
        ProbeLog.Log("UI", message);
        _statusLabel.Text = message;
        _hintTimer.Stop();
        _hintTimer.Start();
    }
}
