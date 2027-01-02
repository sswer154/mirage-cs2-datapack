using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace CS2ModUpdater
{
    public sealed class BufferedPanel : Panel
    {
        public Color BorderColor { get; set; }
        public bool DrawBorder { get; set; }
        public int TopBorderGapStart { get; set; }
        public int TopBorderGapWidth { get; set; }

        public BufferedPanel()
        {
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint
                | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
            UpdateStyles();
            BorderColor = Color.Transparent;
            DrawBorder = false;
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            base.OnPaint(e);
            if (DrawBorder && BorderColor.A > 0)
            {
                using (Pen pen = new Pen(BorderColor, 1f))
                {
                    if (TopBorderGapWidth > 0)
                    {
                        int right = Width - 1;
                        int bottom = Height - 1;
                        int gapStart = Math.Max(0, Math.Min(right, TopBorderGapStart));
                        int gapEnd = Math.Max(gapStart, Math.Min(right, TopBorderGapStart + TopBorderGapWidth));
                        if (gapStart > 0) e.Graphics.DrawLine(pen, 0, 0, gapStart, 0);
                        if (gapEnd < right) e.Graphics.DrawLine(pen, gapEnd, 0, right, 0);
                        e.Graphics.DrawLine(pen, 0, 0, 0, bottom);
                        e.Graphics.DrawLine(pen, right, 0, right, bottom);
                        e.Graphics.DrawLine(pen, 0, bottom, right, bottom);
                    }
                    else
                    {
                        e.Graphics.DrawRectangle(pen, 0, 0, Width - 1, Height - 1);
                    }
                }
            }
        }
    }

    public sealed class DarkTabButton : Control
    {
        private bool active;
        private bool hovered;

        public Color ActiveBack { get; set; }
        public Color InactiveBack { get; set; }
        public Color HoverBack { get; set; }
        public Color ActiveFore { get; set; }
        public Color InactiveFore { get; set; }
        public Color BorderLineColor { get; set; }
        public Color AccentColor { get; set; }
        public int AccentHeight { get; set; }

        public bool Active
        {
            get { return active; }
            set
            {
                if (active != value)
                {
                    active = value;
                    Invalidate();
                }
            }
        }

        public DarkTabButton()
        {
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint
                | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
            Cursor = Cursors.Hand;
            ActiveBack = Color.FromArgb(14, 17, 22);
            InactiveBack = Color.FromArgb(26, 32, 42);
            HoverBack = Color.FromArgb(35, 43, 56);
            ActiveFore = Color.FromArgb(240, 244, 250);
            InactiveFore = Color.FromArgb(148, 162, 180);
            BorderLineColor = Color.FromArgb(56, 68, 86);
            AccentColor = Color.FromArgb(232, 155, 45);
            AccentHeight = 3;
        }

        protected override void OnMouseEnter(EventArgs e)
        {
            hovered = true;
            Invalidate();
            base.OnMouseEnter(e);
        }

        protected override void OnMouseLeave(EventArgs e)
        {
            hovered = false;
            Invalidate();
            base.OnMouseLeave(e);
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Color bg = active ? ActiveBack : (hovered ? HoverBack : InactiveBack);
            Color fg = active ? ActiveFore : (hovered ? Color.FromArgb(214, 224, 236) : InactiveFore);
            using (SolidBrush brush = new SolidBrush(bg))
            {
                e.Graphics.FillRectangle(brush, ClientRectangle);
            }
            if (active && AccentHeight > 0)
            {
                using (SolidBrush ab = new SolidBrush(AccentColor))
                {
                    e.Graphics.FillRectangle(ab, 0, 0, Width, AccentHeight);
                }
            }
            using (Pen pen = new Pen(BorderLineColor, 1f))
            {
                e.Graphics.DrawLine(pen, 0, 0, 0, Height - 1);
                e.Graphics.DrawLine(pen, Width - 1, 0, Width - 1, Height - 1);
                if (!active)
                {
                    e.Graphics.DrawLine(pen, 0, 0, Width - 1, 0);
                    e.Graphics.DrawLine(pen, 0, Height - 1, Width - 1, Height - 1);
                }
            }
            Font drawFont = active ? new Font(Font, FontStyle.Bold) : Font;
            try
            {
                TextRenderer.DrawText(
                    e.Graphics,
                    Text,
                    drawFont,
                    new Rectangle(0, active ? Math.Max(1, AccentHeight / 2) : 0, Width, Height),
                    fg,
                    TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine);
            }
            finally
            {
                if (active) drawFont.Dispose();
            }
        }
    }

    public sealed class DarkButton : Button
    {
        public Color NormalBack { get; set; }
        public Color HoverBack { get; set; }
        public Color PressedBack { get; set; }
        public Color DisabledBack { get; set; }
        public Color NormalFore { get; set; }
        public Color DisabledFore { get; set; }
        public Color BorderLineColor { get; set; }
        public bool ShowBorder { get; set; }

        private bool hovered;
        private bool pressed;

        public DarkButton()
        {
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint
                | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
            FlatStyle = FlatStyle.Flat;
            FlatAppearance.BorderSize = 0;
            Cursor = Cursors.Hand;
            NormalBack = Color.FromArgb(36, 44, 57);
            HoverBack = Color.FromArgb(48, 59, 76);
            PressedBack = Color.FromArgb(30, 36, 47);
            DisabledBack = Color.FromArgb(28, 33, 42);
            NormalFore = Color.FromArgb(228, 234, 242);
            DisabledFore = Color.FromArgb(116, 128, 146);
            BorderLineColor = Color.FromArgb(62, 75, 95);
            ShowBorder = true;
        }

        protected override void OnMouseEnter(EventArgs e)
        {
            hovered = true;
            Invalidate();
            base.OnMouseEnter(e);
        }

        protected override void OnMouseLeave(EventArgs e)
        {
            hovered = false;
            pressed = false;
            Invalidate();
            base.OnMouseLeave(e);
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            if (e.Button == MouseButtons.Left)
            {
                pressed = true;
                Invalidate();
            }
            base.OnMouseDown(e);
        }

        protected override void OnMouseUp(MouseEventArgs e)
        {
            pressed = false;
            Invalidate();
            base.OnMouseUp(e);
        }

        protected override void OnEnabledChanged(EventArgs e)
        {
            Cursor = Enabled ? Cursors.Hand : Cursors.Default;
            Invalidate();
            base.OnEnabledChanged(e);
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Color bg = !Enabled ? DisabledBack : pressed ? PressedBack : hovered ? HoverBack : NormalBack;
            Color fg = Enabled ? NormalFore : DisabledFore;
            using (SolidBrush brush = new SolidBrush(bg))
            {
                e.Graphics.FillRectangle(brush, ClientRectangle);
            }
            if (ShowBorder)
            {
                Color border = Enabled ? BorderLineColor : Color.FromArgb(46, 55, 68);
                using (Pen pen = new Pen(border, 1f))
                {
                    e.Graphics.DrawRectangle(pen, 0, 0, Width - 1, Height - 1);
                }
            }
            TextRenderer.DrawText(
                e.Graphics,
                Text,
                Font,
                ClientRectangle,
                fg,
                TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine | TextFormatFlags.EndEllipsis);
        }
    }

    public sealed class DarkProgressBar : Control
    {
        private int value;
        public Color TrackColor { get; set; }
        public Color FillColor { get; set; }
        public Color BorderColor { get; set; }

        public int Value
        {
            get { return value; }
            set
            {
                int next = Math.Max(0, Math.Min(100, value));
                if (this.value != next)
                {
                    this.value = next;
                    Invalidate();
                }
            }
        }

        public DarkProgressBar()
        {
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint
                | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
            TrackColor = Color.FromArgb(24, 30, 39);
            FillColor = Color.FromArgb(232, 155, 45);
            BorderColor = Color.FromArgb(56, 68, 86);
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            using (SolidBrush track = new SolidBrush(TrackColor))
            {
                e.Graphics.FillRectangle(track, ClientRectangle);
            }
            if (value > 0 && Width > 2 && Height > 2)
            {
                int fillW = (int)Math.Round((Width - 2) * (value / 100.0));
                if (fillW > 0)
                {
                    using (SolidBrush fill = new SolidBrush(FillColor))
                    {
                        e.Graphics.FillRectangle(fill, 1, 1, fillW, Height - 2);
                    }
                }
            }
            using (Pen pen = new Pen(BorderColor, 1f))
            {
                e.Graphics.DrawRectangle(pen, 0, 0, Width - 1, Height - 1);
            }
        }
    }

    public sealed class DarkColorTable : ProfessionalColorTable
    {
        public override Color MenuBorder { get { return Color.FromArgb(62, 75, 95); } }
        public override Color MenuItemBorder { get { return Color.FromArgb(232, 155, 45); } }
        public override Color MenuItemSelected { get { return Color.FromArgb(232, 155, 45); } }
        public override Color ToolStripDropDownBackground { get { return Color.FromArgb(36, 44, 57); } }
        public override Color ImageMarginGradientBegin { get { return Color.FromArgb(36, 44, 57); } }
        public override Color ImageMarginGradientMiddle { get { return Color.FromArgb(36, 44, 57); } }
        public override Color ImageMarginGradientEnd { get { return Color.FromArgb(36, 44, 57); } }
    }

    public sealed class DarkMenuRenderer : ToolStripProfessionalRenderer
    {
        public DarkMenuRenderer() : base(new DarkColorTable()) { }

        protected override void OnRenderItemText(ToolStripItemTextRenderEventArgs e)
        {
            e.TextColor = e.Item.Selected ? Color.FromArgb(18, 22, 28) : Color.FromArgb(228, 234, 242);
            base.OnRenderItemText(e);
        }
    }

    public sealed class DarkSelectBox : Control
    {
        private readonly List<string> items = new List<string>();
        private readonly ContextMenuStrip menu;
        private int selectedIndex = -1;
        private bool hovered;

        public event EventHandler SelectedIndexChanged;
        public Color BoxBack { get; set; }
        public Color HoverBack { get; set; }
        public Color BorderLineColor { get; set; }

        public int SelectedIndex
        {
            get { return selectedIndex; }
            set
            {
                if (value < -1 || value >= items.Count) return;
                if (selectedIndex != value)
                {
                    selectedIndex = value;
                    Invalidate();
                    if (SelectedIndexChanged != null) SelectedIndexChanged(this, EventArgs.Empty);
                }
            }
        }

        public DarkSelectBox()
        {
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint
                | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
            BoxBack = Color.FromArgb(41, 50, 65);
            HoverBack = Color.FromArgb(50, 61, 79);
            BorderLineColor = Color.FromArgb(66, 80, 100);
            ForeColor = Color.FromArgb(228, 234, 242);
            Cursor = Cursors.Hand;
            menu = new ContextMenuStrip();
            menu.ShowImageMargin = false;
            menu.Renderer = new DarkMenuRenderer();
            menu.BackColor = Color.FromArgb(36, 44, 57);
            menu.ForeColor = ForeColor;
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing && menu != null) menu.Dispose();
            base.Dispose(disposing);
        }

        public void SetItems(string[] values)
        {
            items.Clear();
            menu.Items.Clear();
            for (int i = 0; i < values.Length; i++)
            {
                int idx = i;
                items.Add(values[i]);
                ToolStripMenuItem item = new ToolStripMenuItem(values[i]);
                item.Padding = new Padding(6, 5, 16, 5);
                item.Click += delegate { SelectedIndex = idx; };
                menu.Items.Add(item);
            }
            if (items.Count > 0 && selectedIndex < 0) selectedIndex = 0;
            Invalidate();
        }

        protected override void OnFontChanged(EventArgs e)
        {
            base.OnFontChanged(e);
            menu.Font = Font;
        }

        protected override void OnMouseEnter(EventArgs e)
        {
            hovered = true;
            Invalidate();
            base.OnMouseEnter(e);
        }

        protected override void OnMouseLeave(EventArgs e)
        {
            hovered = false;
            Invalidate();
            base.OnMouseLeave(e);
        }

        protected override void OnEnabledChanged(EventArgs e)
        {
            Cursor = Enabled ? Cursors.Hand : Cursors.Default;
            Invalidate();
            base.OnEnabledChanged(e);
        }

        protected override void OnClick(EventArgs e)
        {
            base.OnClick(e);
            if (!Enabled || items.Count == 0) return;
            menu.MinimumSize = new Size(Width, 0);
            menu.Show(this, new Point(0, Height + 2));
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Color bg = !Enabled ? Color.FromArgb(32, 38, 48) : (hovered ? HoverBack : BoxBack);
            Color fg = Enabled ? ForeColor : Color.FromArgb(120, 132, 148);
            using (SolidBrush brush = new SolidBrush(bg))
            {
                e.Graphics.FillRectangle(brush, ClientRectangle);
            }
            using (Pen pen = new Pen(Enabled ? BorderLineColor : Color.FromArgb(46, 55, 68), 1f))
            {
                e.Graphics.DrawRectangle(pen, 0, 0, Width - 1, Height - 1);
            }
            int arrowZone = Math.Max(26, Height - 2);
            Rectangle textRect = new Rectangle(10, 0, Math.Max(0, Width - arrowZone - 10), Height);
            string text = (selectedIndex >= 0 && selectedIndex < items.Count) ? items[selectedIndex] : "";
            TextRenderer.DrawText(
                e.Graphics, text, Font, textRect, fg,
                TextFormatFlags.Left | TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine | TextFormatFlags.EndEllipsis);

            e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
            int cx = Width - arrowZone / 2 - 1;
            int cy = Height / 2;
            int half = Math.Max(4, Height / 7);
            Point[] tri = new Point[]
            {
                new Point(cx - half, cy - half / 2),
                new Point(cx + half, cy - half / 2),
                new Point(cx, cy + half / 2 + 1)
            };
            using (SolidBrush ab = new SolidBrush(Enabled ? Color.FromArgb(180, 194, 212) : Color.FromArgb(95, 106, 122)))
            {
                e.Graphics.FillPolygon(ab, tri);
            }
        }
    }

    public sealed class MainForm : Form
    {
        private static readonly Color BgDark = Color.FromArgb(20, 24, 31);
        private static readonly Color HeaderBg = Color.FromArgb(15, 19, 25);
        private static readonly Color CardBg = Color.FromArgb(30, 37, 48);
        private static readonly Color InputBg = Color.FromArgb(41, 50, 65);
        private static readonly Color LogBg = Color.FromArgb(14, 17, 22);
        private static readonly Color BorderColor = Color.FromArgb(56, 68, 86);
        private static readonly Color AccentGold = Color.FromArgb(232, 155, 45);
        private static readonly Color AccentGoldHover = Color.FromArgb(245, 173, 66);
        private static readonly Color TextMain = Color.FromArgb(228, 234, 242);
        private static readonly Color TextMuted = Color.FromArgb(148, 162, 180);
        private static readonly Color OkGreen = Color.FromArgb(88, 204, 130);
        private static readonly Color ErrRed = Color.FromArgb(238, 102, 102);

        private const int WM_SETREDRAW = 0x000B;

        [DllImport("user32.dll")]
        private static extern IntPtr SendMessage(IntPtr hWnd, int msg, IntPtr wParam, IntPtr lParam);

        private readonly UpdaterConfig config;
        private float dpiScale = 1f;
        private TextBox txtGameDir;
        private Label lblResolved;
        private CheckBox chkResourcePacks;
        private DarkSelectBox cmbMirror;
        private Label lblCustomMirror;
        private BufferedPanel customMirrorWrap;
        private TextBox txtCustomMirror;
        private DarkButton btnUpdate;
        private DarkButton btnCheck;
        private DarkButton btnOpenMods;
        private DarkButton btnCancel;
        private DarkButton btnBrowse;
        private DarkButton btnSelfUpdate;
        private DarkProgressBar progressBar;
        private Label lblStatus;
        private DarkTabButton tabAnnouncement;
        private DarkTabButton tabLog;
        private Label lblAnnMeta;
        private DarkButton btnRefreshAnn;
        private BufferedPanel contentWrap;
        private RichTextBox rtbAnnouncement;
        private TextBox txtLog;
        private Font fontAnnH1;
        private Font fontAnnH2;
        private Font fontAnnH3;
        private Font fontAnnBody;
        private Font fontAnnBold;
        private Font fontAnnItalic;
        private Font fontAnnBlank;
        private CancellationTokenSource cts;
        private CancellationTokenSource annCts;
        private CancellationTokenSource selfCheckCts;
        private SelfUpdateCheckResult pendingSelfUpdate;
        private bool deferSelfUpdate;
        private bool busy;
        private bool selfChecking;
        private bool selfUpdateRestarting;
        private bool cancelling;
        private int syncGeneration;
        private bool annLoading;
        private bool annLoadedOnce;
        private bool showingAnnouncement = true;

        private bool recovering;
        private bool closeAfterWork;

        public MainForm(bool recoverMods = false)
        {
            using (Graphics g = CreateGraphics())
            {
                dpiScale = Math.Max(1f, g.DpiX / 96f);
            }

            fontAnnH1 = new Font("Microsoft YaHei UI", 13.5f, FontStyle.Bold);
            fontAnnH2 = new Font("Microsoft YaHei UI", 11.5f, FontStyle.Bold);
            fontAnnH3 = new Font("Microsoft YaHei UI", 10.5f, FontStyle.Bold);
            fontAnnBody = new Font("Microsoft YaHei UI", 10.5f, FontStyle.Regular);
            fontAnnBold = new Font("Microsoft YaHei UI", 10.5f, FontStyle.Bold);
            fontAnnItalic = new Font("Microsoft YaHei UI", 10f, FontStyle.Italic);
            fontAnnBlank = new Font("Microsoft YaHei UI", 4.5f, FontStyle.Regular);

            config = UpdaterConfig.Load();
            string saved = config.GameDir;
            string detected = PathResolver.AutoDetectGameDir(saved);
            if (!string.IsNullOrEmpty(detected)) config.GameDir = detected;

            InitializeUi();
            UpdateResolvedHint();
            UpdateMirrorInputVisibility();
            SwitchTab(true);
            AppendLog("就绪，点击「检查并更新」即可同步。");
            Shown += async delegate
            {
                Task annTask = LoadAnnouncementAsync();
                if (recoverMods) await RecoverModsAsync(saved);
                if (IsDisposed || closeAfterWork) return;
                Task selfTask = CheckSelfUpdateAsync(true);
                await Task.WhenAll(annTask, selfTask);
            };
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing)
            {
                if (annCts != null)
                {
                    annCts.Cancel();
                    annCts.Dispose();
                    annCts = null;
                }
                if (selfCheckCts != null)
                {
                    selfCheckCts.Cancel();
                    selfCheckCts.Dispose();
                    selfCheckCts = null;
                }
                if (fontAnnH1 != null) { fontAnnH1.Dispose(); fontAnnH1 = null; }
                if (fontAnnH2 != null) { fontAnnH2.Dispose(); fontAnnH2 = null; }
                if (fontAnnH3 != null) { fontAnnH3.Dispose(); fontAnnH3 = null; }
                if (fontAnnBody != null) { fontAnnBody.Dispose(); fontAnnBody = null; }
                if (fontAnnBold != null) { fontAnnBold.Dispose(); fontAnnBold = null; }
                if (fontAnnItalic != null) { fontAnnItalic.Dispose(); fontAnnItalic = null; }
                if (fontAnnBlank != null) { fontAnnBlank.Dispose(); fontAnnBlank = null; }
            }
            base.Dispose(disposing);
        }

        private int D(int px)
        {
            return (int)Math.Round(px * dpiScale);
        }

        public void CaptureScreenshot(string outputPath, string tabMode)
        {
            bool wantLog = string.Equals(tabMode, "log", StringComparison.OrdinalIgnoreCase);
            Show();
            PerformLayout();
            Application.DoEvents();

            if (wantLog)
            {
                SwitchTab(false);
                Application.DoEvents();
            }
            else
            {
                SwitchTab(true);
                DateTime deadline = DateTime.UtcNow.AddSeconds(18);
                while (!annLoadedOnce && DateTime.UtcNow < deadline)
                {
                    Application.DoEvents();
                    Thread.Sleep(40);
                }
                Application.DoEvents();
            }

            UpdateTabGap();
            Refresh();
            Application.DoEvents();
            Thread.Sleep(150);
            Application.DoEvents();
            using (Bitmap bmp = new Bitmap(Width, Height))
            {
                bool captured = false;
                if (!wantLog && IsHandleCreated)
                {
                    try
                    {
                        TopMost = true;
                        Activate();
                        Refresh();
                        Application.DoEvents();
                        using (Graphics g = Graphics.FromImage(bmp))
                        {
                            g.CopyFromScreen(Left, Top, 0, 0, Size);
                        }
                        captured = true;
                    }
                    catch
                    {
                        captured = false;
                    }
                }
                if (!captured)
                {
                    DrawToBitmap(bmp, new Rectangle(0, 0, Width, Height));
                }
                string dir = Path.GetDirectoryName(outputPath);
                if (!string.IsNullOrEmpty(dir) && !Directory.Exists(dir)) Directory.CreateDirectory(dir);
                bmp.Save(outputPath, ImageFormat.Png);
            }
            Close();
        }

        private void InitializeUi()
        {
            AutoScaleMode = AutoScaleMode.None;
            DoubleBuffered = true;
            Text = "CS2 模组更新器";
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = BgDark;
            ForeColor = TextMain;
            Font = new Font("Microsoft YaHei UI", 11f, FontStyle.Regular);
            MaximizeBox = true;

            Rectangle workArea = Screen.PrimaryScreen.WorkingArea;
            int targetW = Math.Min(D(920), (int)(workArea.Width * 0.92));
            int targetH = Math.Min(D(780), (int)(workArea.Height * 0.92));
            ClientSize = new Size(targetW, targetH);
            MinimumSize = new Size(Math.Min(D(760), workArea.Width), Math.Min(D(600), workArea.Height));

            TableLayoutPanel root = new TableLayoutPanel();
            root.Dock = DockStyle.Fill;
            root.ColumnCount = 1;
            root.RowCount = 3;
            root.Padding = new Padding(0);
            root.Margin = new Padding(0);
            root.BackColor = BgDark;
            root.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
            root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
            root.RowStyles.Add(new RowStyle(SizeType.Absolute, Math.Max(2, D(3))));
            root.RowStyles.Add(new RowStyle(SizeType.Percent, 100f));
            Controls.Add(root);

            // Header
            BufferedPanel header = new BufferedPanel();
            header.Dock = DockStyle.Top;
            header.AutoSize = true;
            header.AutoSizeMode = AutoSizeMode.GrowAndShrink;
            header.Size = new Size(0, 0);
            header.BackColor = HeaderBg;
            header.Padding = new Padding(D(28), D(16), D(28), D(14));
            header.Margin = new Padding(0);

            TableLayoutPanel headerLayout = new TableLayoutPanel();
            headerLayout.Dock = DockStyle.Top;
            headerLayout.AutoSize = true;
            headerLayout.AutoSizeMode = AutoSizeMode.GrowAndShrink;
            headerLayout.Size = new Size(0, 0);
            headerLayout.ColumnCount = 2;
            headerLayout.RowCount = 1;
            headerLayout.BackColor = HeaderBg;
            headerLayout.Margin = new Padding(0);
            headerLayout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
            headerLayout.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
            headerLayout.RowStyles.Add(new RowStyle(SizeType.AutoSize));

            Label title = new Label();
            title.Text = "CS2 模组更新器";
            title.Font = new Font("Microsoft YaHei UI", 18f, FontStyle.Bold);
            title.ForeColor = TextMain;
            title.AutoSize = true;
            title.Anchor = AnchorStyles.Left;
            title.Margin = new Padding(0);
            headerLayout.Controls.Add(title, 0, 0);

            FlowLayoutPanel headerRight = new FlowLayoutPanel();
            headerRight.AutoSize = true;
            headerRight.AutoSizeMode = AutoSizeMode.GrowAndShrink;
            headerRight.FlowDirection = FlowDirection.RightToLeft;
            headerRight.WrapContents = false;
            headerRight.BackColor = HeaderBg;
            headerRight.Anchor = AnchorStyles.Right;
            headerRight.Margin = new Padding(D(12), 0, 0, 0);
            headerRight.Padding = new Padding(0);

            btnSelfUpdate = new DarkButton();
            btnSelfUpdate.Text = "检查更新器";
            btnSelfUpdate.Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Regular);
            btnSelfUpdate.Size = new Size(D(108), D(32));
            btnSelfUpdate.Margin = new Padding(D(14), D(2), 0, 0);
            btnSelfUpdate.Click += BtnSelfUpdate_Click;
            headerRight.Controls.Add(btnSelfUpdate);

            Label badge = new Label();
            badge.Text = "Mirage · v" + GitHubSyncEngine.AppVersion;
            badge.Font = new Font("Microsoft YaHei UI", 11f, FontStyle.Bold);
            badge.ForeColor = AccentGold;
            badge.AutoSize = true;
            badge.Margin = new Padding(0, D(6), 0, 0);
            headerRight.Controls.Add(badge);

            headerLayout.Controls.Add(headerRight, 1, 0);

            header.Controls.Add(headerLayout);
            root.Controls.Add(header, 0, 0);

            Panel goldBar = new Panel();
            goldBar.Dock = DockStyle.Fill;
            goldBar.Margin = new Padding(0);
            goldBar.BackColor = AccentGold;
            root.Controls.Add(goldBar, 0, 1);

            // Body container
            TableLayoutPanel body = new TableLayoutPanel();
            body.Dock = DockStyle.Fill;
            body.ColumnCount = 1;
            body.RowCount = 4;
            body.Padding = new Padding(D(24), D(16), D(24), D(18));
            body.Margin = new Padding(0);
            body.BackColor = BgDark;
            body.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
            body.RowStyles.Add(new RowStyle(SizeType.AutoSize)); // Settings card
            body.RowStyles.Add(new RowStyle(SizeType.AutoSize)); // Buttons
            body.RowStyles.Add(new RowStyle(SizeType.AutoSize)); // Status + Progress
            body.RowStyles.Add(new RowStyle(SizeType.Percent, 100f)); // Tabbed panel
            root.Controls.Add(body, 0, 2);

            // Settings Card
            BufferedPanel card = new BufferedPanel();
            card.Dock = DockStyle.Top;
            card.AutoSize = false;
            card.Height = D(176);
            card.BackColor = CardBg;
            card.BorderColor = BorderColor;
            card.DrawBorder = true;
            card.Padding = new Padding(D(20), D(14), D(20), D(12));
            card.Margin = new Padding(0, 0, 0, D(14));

            TableLayoutPanel cardLayout = new TableLayoutPanel();
            cardLayout.Dock = DockStyle.Fill;
            cardLayout.AutoSize = false;
            cardLayout.ColumnCount = 1;
            cardLayout.RowCount = 4;
            cardLayout.BackColor = CardBg;
            cardLayout.Margin = new Padding(0);
            cardLayout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
            cardLayout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
            cardLayout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
            cardLayout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
            cardLayout.RowStyles.Add(new RowStyle(SizeType.AutoSize));

            Label lblDir = new Label();
            lblDir.Text = "游戏目录";
            lblDir.Font = new Font("Microsoft YaHei UI", 11f, FontStyle.Regular);
            lblDir.ForeColor = TextMuted;
            lblDir.AutoSize = true;
            lblDir.Margin = new Padding(0, 0, 0, D(8));
            cardLayout.Controls.Add(lblDir, 0, 0);

            TableLayoutPanel pathRow = new TableLayoutPanel();
            pathRow.Dock = DockStyle.Top;
            pathRow.AutoSize = true;
            pathRow.AutoSizeMode = AutoSizeMode.GrowAndShrink;
            pathRow.Size = new Size(0, 0);
            pathRow.ColumnCount = 2;
            pathRow.RowCount = 1;
            pathRow.BackColor = CardBg;
            pathRow.Margin = new Padding(0, 0, 0, D(8));
            pathRow.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
            pathRow.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
            pathRow.RowStyles.Add(new RowStyle(SizeType.AutoSize));

            BufferedPanel dirWrap = new BufferedPanel();
            dirWrap.Dock = DockStyle.Top;
            dirWrap.Height = D(40);
            dirWrap.BackColor = InputBg;
            dirWrap.BorderColor = Color.FromArgb(66, 80, 100);
            dirWrap.DrawBorder = true;
            dirWrap.Padding = new Padding(D(10), D(7), D(10), D(6));
            dirWrap.Margin = new Padding(0, 0, D(12), 0);

            txtGameDir = new TextBox();
            txtGameDir.Dock = DockStyle.Fill;
            txtGameDir.BorderStyle = BorderStyle.None;
            txtGameDir.BackColor = InputBg;
            txtGameDir.ForeColor = TextMain;
            txtGameDir.Font = new Font("Microsoft YaHei UI", 11f, FontStyle.Regular);
            txtGameDir.Text = config.GameDir;
            txtGameDir.TextChanged += delegate { UpdateResolvedHint(); };
            dirWrap.Controls.Add(txtGameDir);
            pathRow.Controls.Add(dirWrap, 0, 0);

            btnBrowse = new DarkButton();
            btnBrowse.Text = "浏览...";
            btnBrowse.Font = new Font("Microsoft YaHei UI", 11f, FontStyle.Regular);
            btnBrowse.Size = new Size(D(112), D(40));
            btnBrowse.Margin = new Padding(0);
            btnBrowse.Click += BtnBrowse_Click;
            pathRow.Controls.Add(btnBrowse, 1, 0);

            cardLayout.Controls.Add(pathRow, 0, 1);

            lblResolved = new Label();
            lblResolved.Dock = DockStyle.Top;
            lblResolved.AutoSize = true;
            lblResolved.AutoEllipsis = true;
            lblResolved.Font = new Font("Microsoft YaHei UI", 10f, FontStyle.Regular);
            lblResolved.ForeColor = OkGreen;
            lblResolved.Margin = new Padding(0, 0, 0, D(14));
            cardLayout.Controls.Add(lblResolved, 0, 2);

            FlowLayoutPanel optionsRow = new FlowLayoutPanel();
            optionsRow.Dock = DockStyle.Top;
            optionsRow.AutoSize = false;
            optionsRow.Height = D(40);
            optionsRow.FlowDirection = FlowDirection.LeftToRight;
            optionsRow.WrapContents = false;
            optionsRow.BackColor = CardBg;
            optionsRow.Margin = new Padding(0);

            chkResourcePacks = new CheckBox();
            chkResourcePacks.Text = "同时同步资源包";
            chkResourcePacks.Font = new Font("Microsoft YaHei UI", 11f, FontStyle.Regular);
            chkResourcePacks.ForeColor = TextMain;
            chkResourcePacks.BackColor = CardBg;
            chkResourcePacks.AutoSize = true;
            chkResourcePacks.Checked = config.SyncResourcePacks;
            chkResourcePacks.Margin = new Padding(0, D(6), D(28), 0);
            optionsRow.Controls.Add(chkResourcePacks);

            Label lblMirror = new Label();
            lblMirror.Text = "下载线路：";
            lblMirror.Font = new Font("Microsoft YaHei UI", 11f, FontStyle.Regular);
            lblMirror.ForeColor = TextMuted;
            lblMirror.AutoSize = true;
            lblMirror.Margin = new Padding(0, D(7), D(6), 0);
            optionsRow.Controls.Add(lblMirror);

            cmbMirror = new DarkSelectBox();
            cmbMirror.Font = new Font("Microsoft YaHei UI", 11f, FontStyle.Regular);
            cmbMirror.Size = new Size(D(196), D(36));
            cmbMirror.Margin = new Padding(0, 0, D(18), 0);
            cmbMirror.SetItems(new string[]
            {
                "GitHub 直连",
                "ghfast.top 加速",
                "gh-proxy.com 加速",
                "自定义镜像前缀"
            });
            cmbMirror.SelectedIndex = Math.Max(0, Math.Min(3, config.MirrorMode));
            cmbMirror.SelectedIndexChanged += delegate { UpdateMirrorInputVisibility(); };
            optionsRow.Controls.Add(cmbMirror);

            lblCustomMirror = new Label();
            lblCustomMirror.Text = "前缀：";
            lblCustomMirror.Font = new Font("Microsoft YaHei UI", 11f, FontStyle.Regular);
            lblCustomMirror.ForeColor = TextMuted;
            lblCustomMirror.AutoSize = true;
            lblCustomMirror.Margin = new Padding(0, D(7), D(6), 0);
            optionsRow.Controls.Add(lblCustomMirror);

            customMirrorWrap = new BufferedPanel();
            customMirrorWrap.Size = new Size(D(240), D(36));
            customMirrorWrap.BackColor = InputBg;
            customMirrorWrap.BorderColor = Color.FromArgb(66, 80, 100);
            customMirrorWrap.DrawBorder = true;
            customMirrorWrap.Padding = new Padding(D(8), D(5), D(8), D(4));
            customMirrorWrap.Margin = new Padding(0);

            txtCustomMirror = new TextBox();
            txtCustomMirror.Dock = DockStyle.Fill;
            txtCustomMirror.BorderStyle = BorderStyle.None;
            txtCustomMirror.BackColor = InputBg;
            txtCustomMirror.ForeColor = TextMain;
            txtCustomMirror.Font = new Font("Microsoft YaHei UI", 10.5f, FontStyle.Regular);
            txtCustomMirror.Text = config.CustomMirrorPrefix;
            customMirrorWrap.Controls.Add(txtCustomMirror);
            optionsRow.Controls.Add(customMirrorWrap);

            cardLayout.Controls.Add(optionsRow, 0, 3);
            card.Controls.Add(cardLayout);
            body.Controls.Add(card, 0, 0);

            // Action Buttons Bar
            TableLayoutPanel buttonRow = new TableLayoutPanel();
            buttonRow.Dock = DockStyle.Top;
            buttonRow.AutoSize = false;
            buttonRow.Height = D(44);
            buttonRow.ColumnCount = 2;
            buttonRow.RowCount = 1;
            buttonRow.BackColor = BgDark;
            buttonRow.Margin = new Padding(0, 0, 0, D(16));
            buttonRow.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
            buttonRow.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
            buttonRow.RowStyles.Add(new RowStyle(SizeType.Absolute, D(44)));

            FlowLayoutPanel leftButtons = new FlowLayoutPanel();
            leftButtons.Dock = DockStyle.Fill;
            leftButtons.AutoSize = false;
            leftButtons.FlowDirection = FlowDirection.LeftToRight;
            leftButtons.WrapContents = false;
            leftButtons.BackColor = BgDark;
            leftButtons.Margin = new Padding(0);

            btnUpdate = new DarkButton();
            btnUpdate.Text = "检查并更新";
            btnUpdate.Font = new Font("Microsoft YaHei UI", 11.5f, FontStyle.Bold);
            btnUpdate.Size = new Size(D(164), D(44));
            btnUpdate.NormalBack = AccentGold;
            btnUpdate.HoverBack = AccentGoldHover;
            btnUpdate.PressedBack = Color.FromArgb(210, 136, 32);
            btnUpdate.NormalFore = Color.FromArgb(18, 22, 28);
            btnUpdate.ShowBorder = false;
            btnUpdate.Margin = new Padding(0, 0, D(12), 0);
            btnUpdate.Click += async delegate { await RunSyncAsync(false); };
            leftButtons.Controls.Add(btnUpdate);

            btnCheck = new DarkButton();
            btnCheck.Text = "仅检查更新";
            btnCheck.Font = new Font("Microsoft YaHei UI", 11f, FontStyle.Regular);
            btnCheck.Size = new Size(D(138), D(44));
            btnCheck.Margin = new Padding(0, 0, D(12), 0);
            btnCheck.Click += async delegate { await RunSyncAsync(true); };
            leftButtons.Controls.Add(btnCheck);

            btnOpenMods = new DarkButton();
            btnOpenMods.Text = "打开 mods 目录";
            btnOpenMods.Font = new Font("Microsoft YaHei UI", 11f, FontStyle.Regular);
            btnOpenMods.Size = new Size(D(168), D(44));
            btnOpenMods.Margin = new Padding(0);
            btnOpenMods.Click += BtnOpenMods_Click;
            leftButtons.Controls.Add(btnOpenMods);

            buttonRow.Controls.Add(leftButtons, 0, 0);

            btnCancel = new DarkButton();
            btnCancel.Text = "取消";
            btnCancel.Font = new Font("Microsoft YaHei UI", 11f, FontStyle.Regular);
            btnCancel.Size = new Size(D(98), D(44));
            btnCancel.Margin = new Padding(D(12), 0, 0, 0);
            btnCancel.Enabled = false;
            btnCancel.Click += delegate { RequestCancel(); };
            buttonRow.Controls.Add(btnCancel, 1, 0);

            body.Controls.Add(buttonRow, 0, 1);

            // Status + Progress
            TableLayoutPanel progressBlock = new TableLayoutPanel();
            progressBlock.Dock = DockStyle.Top;
            progressBlock.AutoSize = false;
            progressBlock.Height = D(44);
            progressBlock.ColumnCount = 1;
            progressBlock.RowCount = 2;
            progressBlock.BackColor = BgDark;
            progressBlock.Margin = new Padding(0, 0, 0, D(12));
            progressBlock.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
            progressBlock.RowStyles.Add(new RowStyle(SizeType.AutoSize));
            progressBlock.RowStyles.Add(new RowStyle(SizeType.Absolute, D(12)));

            lblStatus = new Label();
            lblStatus.Text = "等待操作";
            lblStatus.Font = new Font("Microsoft YaHei UI", 10.5f, FontStyle.Regular);
            lblStatus.ForeColor = TextMuted;
            lblStatus.AutoSize = true;
            lblStatus.Margin = new Padding(0, 0, 0, D(8));
            progressBlock.Controls.Add(lblStatus, 0, 0);

            progressBar = new DarkProgressBar();
            progressBar.Dock = DockStyle.Fill;
            progressBar.Height = D(12);
            progressBar.Margin = new Padding(0);
            progressBlock.Controls.Add(progressBar, 0, 1);

            body.Controls.Add(progressBlock, 0, 2);

            // Tabbed Announcement / Log Panel
            TableLayoutPanel bottomLayout = new TableLayoutPanel();
            bottomLayout.Dock = DockStyle.Fill;
            bottomLayout.ColumnCount = 1;
            bottomLayout.RowCount = 2;
            bottomLayout.BackColor = BgDark;
            bottomLayout.Margin = new Padding(0);
            bottomLayout.Padding = new Padding(0);
            bottomLayout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
            bottomLayout.RowStyles.Add(new RowStyle(SizeType.Absolute, D(38)));
            bottomLayout.RowStyles.Add(new RowStyle(SizeType.Percent, 100f));

            TableLayoutPanel tabBar = new TableLayoutPanel();
            tabBar.Dock = DockStyle.Fill;
            tabBar.ColumnCount = 2;
            tabBar.RowCount = 1;
            tabBar.BackColor = BgDark;
            tabBar.Margin = new Padding(0);
            tabBar.Padding = new Padding(0);
            tabBar.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
            tabBar.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
            tabBar.RowStyles.Add(new RowStyle(SizeType.Absolute, D(38)));

            FlowLayoutPanel tabButtons = new FlowLayoutPanel();
            tabButtons.Dock = DockStyle.Fill;
            tabButtons.AutoSize = true;
            tabButtons.AutoSizeMode = AutoSizeMode.GrowAndShrink;
            tabButtons.FlowDirection = FlowDirection.LeftToRight;
            tabButtons.WrapContents = false;
            tabButtons.BackColor = BgDark;
            tabButtons.Margin = new Padding(0);
            tabButtons.Padding = new Padding(0);

            tabAnnouncement = new DarkTabButton();
            tabAnnouncement.Text = "更新公告";
            tabAnnouncement.Font = new Font("Microsoft YaHei UI", 10.5f, FontStyle.Regular);
            tabAnnouncement.Size = new Size(D(124), D(38));
            tabAnnouncement.AccentHeight = Math.Max(2, D(3));
            tabAnnouncement.Margin = new Padding(0);
            tabAnnouncement.Click += delegate { SwitchTab(true); };
            tabButtons.Controls.Add(tabAnnouncement);

            tabLog = new DarkTabButton();
            tabLog.Text = "运行日志";
            tabLog.Font = new Font("Microsoft YaHei UI", 10.5f, FontStyle.Regular);
            tabLog.Size = new Size(D(124), D(38));
            tabLog.AccentHeight = Math.Max(2, D(3));
            tabLog.Margin = new Padding(D(6), 0, 0, 0);
            tabLog.Click += delegate { SwitchTab(false); };
            tabButtons.Controls.Add(tabLog);

            tabBar.Controls.Add(tabButtons, 0, 0);

            FlowLayoutPanel tabRight = new FlowLayoutPanel();
            tabRight.Dock = DockStyle.Fill;
            tabRight.FlowDirection = FlowDirection.RightToLeft;
            tabRight.WrapContents = false;
            tabRight.BackColor = BgDark;
            tabRight.Margin = new Padding(0);
            tabRight.Padding = new Padding(0, D(2), 0, 0);

            btnRefreshAnn = new DarkButton();
            btnRefreshAnn.Text = "刷新公告";
            btnRefreshAnn.Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Regular);
            btnRefreshAnn.Size = new Size(D(96), D(32));
            btnRefreshAnn.Margin = new Padding(D(10), 0, 0, 0);
            btnRefreshAnn.Click += async delegate { await LoadAnnouncementAsync(); };
            tabRight.Controls.Add(btnRefreshAnn);

            lblAnnMeta = new Label();
            lblAnnMeta.Text = "正在拉取...";
            lblAnnMeta.Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Regular);
            lblAnnMeta.ForeColor = TextMuted;
            lblAnnMeta.AutoSize = true;
            lblAnnMeta.Margin = new Padding(0, D(7), 0, 0);
            tabRight.Controls.Add(lblAnnMeta);

            tabBar.Controls.Add(tabRight, 1, 0);
            bottomLayout.Controls.Add(tabBar, 0, 0);

            contentWrap = new BufferedPanel();
            contentWrap.Dock = DockStyle.Fill;
            contentWrap.BackColor = LogBg;
            contentWrap.BorderColor = BorderColor;
            contentWrap.DrawBorder = true;
            contentWrap.Padding = new Padding(D(14), D(12), D(8), D(12));
            contentWrap.Margin = new Padding(0);
            contentWrap.Resize += delegate { UpdateTabGap(); };

            rtbAnnouncement = new RichTextBox();
            rtbAnnouncement.Dock = DockStyle.Fill;
            rtbAnnouncement.ReadOnly = true;
            rtbAnnouncement.BorderStyle = BorderStyle.None;
            rtbAnnouncement.BackColor = LogBg;
            rtbAnnouncement.ForeColor = Color.FromArgb(212, 222, 234);
            rtbAnnouncement.Font = fontAnnBody;
            rtbAnnouncement.ScrollBars = RichTextBoxScrollBars.Vertical;
            rtbAnnouncement.WordWrap = true;
            rtbAnnouncement.DetectUrls = true;
            rtbAnnouncement.TabStop = false;
            rtbAnnouncement.Text = "正在拉取最新更新公告...";
            rtbAnnouncement.LinkClicked += RtbAnnouncement_LinkClicked;
            contentWrap.Controls.Add(rtbAnnouncement);

            txtLog = new TextBox();
            txtLog.Dock = DockStyle.Fill;
            txtLog.Multiline = true;
            txtLog.ReadOnly = true;
            txtLog.ScrollBars = ScrollBars.Vertical;
            txtLog.BorderStyle = BorderStyle.None;
            txtLog.BackColor = LogBg;
            txtLog.ForeColor = Color.FromArgb(204, 214, 226);
            txtLog.Font = new Font("Microsoft YaHei UI", 10.5f, FontStyle.Regular);
            txtLog.Visible = false;
            contentWrap.Controls.Add(txtLog);

            bottomLayout.Controls.Add(contentWrap, 0, 1);
            body.Controls.Add(bottomLayout, 0, 3);

            FormClosing += MainForm_FormClosing;
        }

        private void SwitchTab(bool showAnnouncement)
        {
            showingAnnouncement = showAnnouncement;
            tabAnnouncement.Active = showAnnouncement;
            tabLog.Active = !showAnnouncement;
            rtbAnnouncement.Visible = showAnnouncement;
            txtLog.Visible = !showAnnouncement;
            lblAnnMeta.Visible = showAnnouncement;
            btnRefreshAnn.Visible = showAnnouncement;
            UpdateTabGap();
        }

        private void UpdateTabGap()
        {
            if (contentWrap == null || tabAnnouncement == null || tabLog == null) return;
            DarkTabButton activeTab = showingAnnouncement ? tabAnnouncement : tabLog;
            contentWrap.TopBorderGapStart = activeTab.Left + 1;
            contentWrap.TopBorderGapWidth = Math.Max(0, activeTab.Width - 2);
            contentWrap.Invalidate();
        }

        private void RtbAnnouncement_LinkClicked(object sender, LinkClickedEventArgs e)
        {
            if (string.IsNullOrEmpty(e.LinkText)) return;
            Uri uri;
            if (!Uri.TryCreate(e.LinkText, UriKind.Absolute, out uri)) return;
            if (uri.Scheme != Uri.UriSchemeHttp && uri.Scheme != Uri.UriSchemeHttps) return;
            try
            {
                Process.Start(uri.AbsoluteUri);
            }
            catch
            {
            }
        }

        private async Task LoadAnnouncementAsync()
        {
            if (annLoading) return;
            annLoading = true;
            btnRefreshAnn.Enabled = false;
            lblAnnMeta.ForeColor = TextMuted;
            lblAnnMeta.Text = "正在拉取...";

            if (annCts != null)
            {
                annCts.Cancel();
                annCts.Dispose();
            }
            annCts = new CancellationTokenSource();
            int mirrorMode = cmbMirror.SelectedIndex;
            string customPrefix = txtCustomMirror.Text.Trim();

            try
            {
                AnnouncementResult res = await GitHubSyncEngine.FetchAnnouncementAsync(mirrorMode, customPrefix, annCts.Token);
                if (IsDisposed) return;
                RenderAnnouncement(res.Content);
                lblAnnMeta.ForeColor = res.IsLocalFallback ? AccentGold : OkGreen;
                lblAnnMeta.Text = "来源：" + res.SourceLabel;
            }
            catch (OperationCanceledException)
            {
            }
            catch (Exception ex)
            {
                if (IsDisposed) return;
                lblAnnMeta.ForeColor = ErrRed;
                lblAnnMeta.Text = "加载失败";
                RenderAnnouncementError(ex.Message);
            }
            finally
            {
                annLoading = false;
                annLoadedOnce = true;
                if (!IsDisposed && btnRefreshAnn != null) btnRefreshAnn.Enabled = true;
            }
        }

        private void RenderAnnouncementError(string message)
        {
            if (rtbAnnouncement.IsHandleCreated) SendMessage(rtbAnnouncement.Handle, WM_SETREDRAW, IntPtr.Zero, IntPtr.Zero);
            try
            {
                rtbAnnouncement.Clear();
                AppendRich("暂时无法拉取更新公告", fontAnnH2, ErrRed);
                AppendRich("\r\n\r\n" + message, fontAnnBody, TextMuted);
                AppendRich("\r\n\r\n可以在上方「下载线路」切换镜像加速或检查代理后，点击右上角「刷新公告」重试。", fontAnnBody, Color.FromArgb(204, 214, 226));
                rtbAnnouncement.Select(0, 0);
                rtbAnnouncement.ScrollToCaret();
            }
            finally
            {
                if (rtbAnnouncement.IsHandleCreated)
                {
                    SendMessage(rtbAnnouncement.Handle, WM_SETREDRAW, new IntPtr(1), IntPtr.Zero);
                    rtbAnnouncement.Refresh();
                }
            }
        }

        private void RenderAnnouncement(string markdown)
        {
            List<AnnouncementLine> lines = AnnouncementParser.Parse(markdown);
            Color bodyColor = Color.FromArgb(212, 222, 234);
            Color boldColor = Color.FromArgb(244, 248, 255);
            Color codeColor = Color.FromArgb(245, 202, 120);
            Color h2Color = Color.FromArgb(124, 198, 255);
            Color dividerColor = Color.FromArgb(58, 70, 88);

            if (rtbAnnouncement.IsHandleCreated) SendMessage(rtbAnnouncement.Handle, WM_SETREDRAW, IntPtr.Zero, IntPtr.Zero);
            try
            {
                rtbAnnouncement.Clear();
                for (int i = 0; i < lines.Count; i++)
                {
                    AnnouncementLine line = lines[i];
                    if (i > 0)
                    {
                        bool prevBlank = lines[i - 1].Kind == AnnouncementLineKind.Blank;
                        AppendRich("\r\n", prevBlank ? fontAnnBlank : fontAnnBody, bodyColor);
                    }

                    switch (line.Kind)
                    {
                        case AnnouncementLineKind.Blank:
                            AppendRich(" ", fontAnnBlank, bodyColor);
                            break;
                        case AnnouncementLineKind.Divider:
                            AppendRich("────────────────────────────────────────", fontAnnBody, dividerColor);
                            break;
                        case AnnouncementLineKind.Heading1:
                            AppendSpans(line.Spans, fontAnnH1, fontAnnH1, fontAnnH1, fontAnnH1, AccentGold, AccentGold, codeColor);
                            break;
                        case AnnouncementLineKind.Heading2:
                            AppendRich("◆ ", fontAnnH2, AccentGold);
                            AppendSpans(line.Spans, fontAnnH2, fontAnnH2, fontAnnH2, fontAnnH2, h2Color, h2Color, codeColor);
                            break;
                        case AnnouncementLineKind.Heading3:
                            AppendSpans(line.Spans, fontAnnH3, fontAnnH3, fontAnnH3, fontAnnH3, TextMain, boldColor, codeColor);
                            break;
                        case AnnouncementLineKind.Bullet:
                            AppendRich("• ", fontAnnBody, AccentGold);
                            AppendSpans(line.Spans, fontAnnBody, fontAnnBold, fontAnnBody, fontAnnItalic, bodyColor, boldColor, codeColor);
                            break;
                        case AnnouncementLineKind.SubBullet:
                            AppendRich("    ◦ ", fontAnnBody, TextMuted);
                            AppendSpans(line.Spans, fontAnnBody, fontAnnBold, fontAnnBody, fontAnnItalic, Color.FromArgb(190, 202, 218), boldColor, codeColor);
                            break;
                        case AnnouncementLineKind.ItalicNote:
                            AppendSpans(line.Spans, fontAnnItalic, fontAnnBold, fontAnnBody, fontAnnItalic, TextMuted, boldColor, codeColor);
                            break;
                        default:
                            AppendSpans(line.Spans, fontAnnBody, fontAnnBold, fontAnnBody, fontAnnItalic, bodyColor, boldColor, codeColor);
                            break;
                    }
                }
                rtbAnnouncement.Select(0, 0);
                rtbAnnouncement.ScrollToCaret();
            }
            finally
            {
                if (rtbAnnouncement.IsHandleCreated)
                {
                    SendMessage(rtbAnnouncement.Handle, WM_SETREDRAW, new IntPtr(1), IntPtr.Zero);
                    rtbAnnouncement.Refresh();
                }
            }
        }

        private void AppendSpans(
            List<InlineSpan> spans,
            Font normalFont,
            Font boldFont,
            Font codeFont,
            Font italicFont,
            Color normalColor,
            Color boldColor,
            Color codeColor)
        {
            for (int i = 0; i < spans.Count; i++)
            {
                InlineSpan span = spans[i];
                if (span.Kind == InlineKind.Bold) AppendRich(span.Text, boldFont, boldColor);
                else if (span.Kind == InlineKind.Code) AppendRich(span.Text, codeFont, codeColor);
                else if (span.Kind == InlineKind.Italic) AppendRich(span.Text, italicFont, TextMuted);
                else AppendRich(span.Text, normalFont, normalColor);
            }
        }

        private void AppendRich(string text, Font font, Color color)
        {
            rtbAnnouncement.SelectionStart = rtbAnnouncement.TextLength;
            rtbAnnouncement.SelectionLength = 0;
            rtbAnnouncement.SelectionFont = font;
            rtbAnnouncement.SelectionColor = color;
            rtbAnnouncement.AppendText(text);
        }

        private void UpdateMirrorInputVisibility()
        {
            bool showCustom = cmbMirror.SelectedIndex == 3;
            lblCustomMirror.Visible = showCustom;
            customMirrorWrap.Visible = showCustom;
        }

        private void UpdateResolvedHint()
        {
            TargetPaths paths = PathResolver.ResolveTarget(txtGameDir.Text);
            if (paths.Valid)
            {
                lblResolved.ForeColor = OkGreen;
                lblResolved.Text = "✓ 已定位：" + paths.ModsDir;
            }
            else
            {
                lblResolved.ForeColor = ErrRed;
                lblResolved.Text = paths.Message;
            }
        }

        private void BtnBrowse_Click(object sender, EventArgs e)
        {
            using (FolderBrowserDialog dialog = new FolderBrowserDialog())
            {
                dialog.Description = "选择游戏目录";
                dialog.ShowNewFolderButton = false;
                if (Directory.Exists(txtGameDir.Text)) dialog.SelectedPath = txtGameDir.Text;
                if (dialog.ShowDialog(this) == DialogResult.OK)
                {
                    TargetPaths resolved = PathResolver.ResolveTarget(dialog.SelectedPath);
                    txtGameDir.Text = resolved.Valid && !string.IsNullOrEmpty(resolved.VersionDir)
                        ? resolved.VersionDir : dialog.SelectedPath;
                    SaveConfig();
                }
            }
        }

        private void BtnOpenMods_Click(object sender, EventArgs e)
        {
            TargetPaths paths = PathResolver.ResolveTarget(txtGameDir.Text);
            if (!paths.Valid)
            {
                MessageBox.Show(this, paths.Message, "提示", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                return;
            }
            try
            {
                if (!Directory.Exists(paths.ModsDir)) Directory.CreateDirectory(paths.ModsDir);
                Process.Start("explorer.exe", "\"" + paths.ModsDir + "\"");
            }
            catch (Exception ex)
            {
                MessageBox.Show(this, "打开目录失败：" + ex.Message, "错误", MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
        }

        private void SaveConfig()
        {
            config.GameDir = txtGameDir.Text.Trim();
            config.SyncResourcePacks = chkResourcePacks.Checked;
            config.MirrorMode = cmbMirror.SelectedIndex;
            config.CustomMirrorPrefix = txtCustomMirror.Text.Trim();
            config.Save();
        }

        private void RequestCancel()
        {
            if (cts == null || cts.IsCancellationRequested || cancelling) return;
            cancelling = true;
            btnCancel.Enabled = false;
            btnCancel.Text = "正在取消...";
            lblStatus.Text = "正在取消当前任务...";
            AppendLog("正在取消当前任务...");
            cts.Cancel();
        }

        private void SetBusy(bool value)
        {
            busy = value;
            if (!value) cancelling = false;
            btnUpdate.Enabled = !value;
            btnCheck.Enabled = !value;
            btnBrowse.Enabled = !value;
            txtGameDir.Enabled = !value;
            chkResourcePacks.Enabled = !value;
            cmbMirror.Enabled = !value;
            txtCustomMirror.Enabled = !value;
            if (btnSelfUpdate != null) btnSelfUpdate.Enabled = !value && !selfChecking;
            btnCancel.Text = value && cancelling ? "正在取消..." : "取消";
            btnCancel.Enabled = value && !cancelling;
            if (!value && closeAfterWork && !IsDisposed) BeginInvoke(new Action(Close));
        }

        private void ApplySelfUpdateButtonStyle()
        {
            if (IsDisposed || btnSelfUpdate == null) return;
            if (pendingSelfUpdate != null && pendingSelfUpdate.UpdateAvailable)
            {
                string ver = pendingSelfUpdate.RemoteVersion;
                string label = ver.StartsWith("v", StringComparison.OrdinalIgnoreCase) || ver == "新版"
                    ? "更新器 " + ver : "更新至 v" + ver;
                btnSelfUpdate.Text = label;
                btnSelfUpdate.Size = new Size(D(132), D(32));
                btnSelfUpdate.NormalBack = AccentGold;
                btnSelfUpdate.HoverBack = AccentGoldHover;
                btnSelfUpdate.PressedBack = Color.FromArgb(210, 136, 32);
                btnSelfUpdate.NormalFore = Color.FromArgb(18, 22, 28);
                btnSelfUpdate.ShowBorder = false;
            }
            else
            {
                btnSelfUpdate.Text = selfChecking ? "检查中..." : "检查更新器";
                btnSelfUpdate.Size = new Size(D(108), D(32));
                btnSelfUpdate.NormalBack = Color.FromArgb(36, 44, 57);
                btnSelfUpdate.HoverBack = Color.FromArgb(48, 59, 76);
                btnSelfUpdate.PressedBack = Color.FromArgb(30, 36, 47);
                btnSelfUpdate.NormalFore = TextMain;
                btnSelfUpdate.ShowBorder = true;
            }
            btnSelfUpdate.Enabled = !busy && !selfChecking;
            btnSelfUpdate.Invalidate();
        }

        private async void BtnSelfUpdate_Click(object sender, EventArgs e)
        {
            if (busy || selfChecking) return;
            if (pendingSelfUpdate != null && pendingSelfUpdate.UpdateAvailable && pendingSelfUpdate.RemoteMeta != null)
            {
                await PromptAndRunSelfUpdateAsync(pendingSelfUpdate);
                return;
            }
            await CheckSelfUpdateAsync(false);
        }

        private async Task CheckSelfUpdateAsync(bool silent)
        {
            if (selfChecking || IsDisposed) return;
            selfChecking = true;
            ApplySelfUpdateButtonStyle();

            if (selfCheckCts != null)
            {
                selfCheckCts.Cancel();
                selfCheckCts.Dispose();
            }
            selfCheckCts = new CancellationTokenSource();
            int mirrorMode = cmbMirror.SelectedIndex;
            string customPrefix = txtCustomMirror.Text.Trim();

            try
            {
                var token = selfCheckCts.Token;
                var res = await Task.Run(() => SelfUpdateEngine.CheckForUpdateAsync(mirrorMode, customPrefix, token), token);
                if (IsDisposed) return;
                pendingSelfUpdate = res.UpdateAvailable ? res : null;
                if (res.UpdateAvailable)
                {
                    string verText = res.RemoteVersion == "新版" ? "新版" : "v" + res.RemoteVersion;
                    AppendLog("发现更新器" + verText + "（当前 v" + res.CurrentVersion + "，来源：" + res.SourceLabel + "），可点击右上角按钮更新。");
                    if (!silent)
                    {
                        selfChecking = false;
                        ApplySelfUpdateButtonStyle();
                        await PromptAndRunSelfUpdateAsync(res);
                        return;
                    }
                }
                else if (!silent)
                {
                    AppendLog("更新器已是最新版本（v" + res.CurrentVersion + "，来源：" + res.SourceLabel + "）。");
                    MessageBox.Show(this, "当前更新器（v" + res.CurrentVersion + "）已是最新版本。", "检查更新器",
                        MessageBoxButtons.OK, MessageBoxIcon.Information);
                }
            }
            catch (OperationCanceledException)
            {
            }
            catch (Exception ex)
            {
                if (IsDisposed) return;
                if (!silent)
                {
                    AppendLog("检查更新器失败：" + ex.Message);
                    MessageBox.Show(this, ex.Message, "检查更新器失败", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                }
            }
            finally
            {
                selfChecking = false;
                if (!IsDisposed) ApplySelfUpdateButtonStyle();
            }
        }

        // Return true only if an interrupted mod sync should proceed now.
        private async Task<bool> PromptAndRunSelfUpdateAsync(SelfUpdateCheckResult info)
        {
            if (busy || info == null || info.RemoteMeta == null) return false;
            string targetVer = info.RemoteVersion == "新版" ? "最新版本" : "v" + info.RemoteVersion;
            string sizeHint = info.RemoteMeta.Size > 0
                ? "\n文件大小：" + GitHubSyncEngine.FormatBytes(info.RemoteMeta.Size) : "";
            DialogResult dr = MessageBox.Show(
                this,
                "检测到更新器 " + targetVer + "（当前 v" + info.CurrentVersion + "）。" + sizeHint + "\n\n是否立即下载新版更新器并自动重启？",
                "更新器有新版本",
                MessageBoxButtons.YesNo,
                MessageBoxIcon.Information);
            deferSelfUpdate = true;
            if (dr != DialogResult.Yes) return true;
            return await RunSelfUpdateAsync(info.RemoteMeta);
        }

        private async Task<bool> RunSelfUpdateAsync(UpdaterMeta meta)
        {
            if (busy || meta == null) return false;
            string selfPath = SelfUpdateEngine.GetCurrentExePath();
            SaveConfig();
            int mirrorMode = cmbMirror.SelectedIndex;
            string customPrefix = txtCustomMirror.Text.Trim();

            SwitchTab(false);
            int myGen = ++syncGeneration;
            cancelling = false;
            SetBusy(true);
            cts = new CancellationTokenSource();
            SetProgressForRun(5, "准备下载更新器...", myGen);
            AppendLog("开始自更新（" + GitHubSyncEngine.MirrorLabel(mirrorMode) + "）");

            string downloadedExe = null;
            try
            {
                var token = cts.Token;
                try
                {
                    await Task.Run(() => SelfUpdateEngine.EnsureDirectoryWritable(selfPath), token);
                }
                catch (IOException ex)
                {
                    token.ThrowIfCancellationRequested();
                    AppendLog("无法自更新，可继续同步模组。" + ex.Message);
                    SetProgressForRun(0, "已跳过自更新", myGen);
                    MessageBox.Show(this, ex.Message, "无法自更新", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                    return true;
                }
                downloadedExe = await Task.Run(() => SelfUpdateEngine.DownloadSelfUpdateAsync(
                    meta,
                    mirrorMode,
                    customPrefix,
                    AppendLog,
                    delegate(SyncProgress p)
                    {
                        if (!token.IsCancellationRequested)
                            SetProgressForRun(p.Percent, p.Status, myGen);
                    },
                    token), token);

                token.ThrowIfCancellationRequested();
                SetProgressForRun(100, "下载校验完成，正在重启替换...", myGen);
                AppendLog("更新器校验通过，正在启动替换并自动重启...");
                await Task.Run(() => SelfUpdateEngine.LaunchApplyUpdateHelper(downloadedExe, selfPath, meta, token), token);
                selfUpdateRestarting = true;
                Close();
                return false;
            }
            catch (OperationCanceledException)
            {
                SetProgressForRun(0, "已取消", myGen);
                AppendLog("已取消更新器自更新。");
            }
            catch (Exception ex)
            {
                if (cts != null && cts.IsCancellationRequested)
                {
                    SetProgressForRun(0, "已取消", myGen);
                    AppendLog("已取消更新器自更新。");
                }
                else
                {
                    SetProgressForRun(0, "自更新失败", myGen);
                    AppendLog("更新器自更新失败：" + ex.Message);
                    MessageBox.Show(this, ex.Message, "自更新失败", MessageBoxButtons.OK, MessageBoxIcon.Error);
                }
            }
            finally
            {
                if (!selfUpdateRestarting)
                {
                    if (downloadedExe != null)
                    {
                        try { File.Delete(downloadedExe); }
                        catch (Exception ex) { AppendLog("无法清理更新器临时文件。" + ex.Message); }
                    }
                    syncGeneration++;
                    if (cts != null)
                    {
                        cts.Dispose();
                        cts = null;
                    }
                    SetBusy(false);
                }
            }
            return false;
        }

        private void AppendLog(string message)
        {
            if (InvokeRequired)
            {
                BeginInvoke(new Action<string>(AppendLog), message);
                return;
            }
            string line = "[" + DateTime.Now.ToString("HH:mm:ss") + "] " + message + Environment.NewLine;
            txtLog.AppendText(line);
        }

        private void SetProgress(int pct, string status)
        {
            SetProgressForRun(pct, status, syncGeneration);
        }

        private void SetProgressForRun(int pct, string status, int gen)
        {
            if (gen != syncGeneration) return;
            if (InvokeRequired)
            {
                BeginInvoke(new Action<int, string, int>(SetProgressForRun), pct, status, gen);
                return;
            }
            if (cancelling && !string.Equals(status, "已取消", StringComparison.Ordinal)) return;
            progressBar.Value = Math.Max(0, Math.Min(100, pct));
            if (!string.IsNullOrEmpty(status)) lblStatus.Text = status;
        }

        private static bool SavedTarget(string saved, TargetPaths target)
        {
            if (string.IsNullOrWhiteSpace(saved)) return false;
            string path = saved.Trim().Trim('"').TrimEnd('\\', '/');
            return string.Equals(path, target.VersionDir, StringComparison.OrdinalIgnoreCase)
                || string.Equals(path, target.ModsDir, StringComparison.OrdinalIgnoreCase);
        }

        private static async Task<List<RemoteEntry>> GetRecoveryListingAsync(int mirrorMode, string customPrefix, CancellationToken token)
        {
            using (var timeout = CancellationTokenSource.CreateLinkedTokenSource(token))
            {
                timeout.CancelAfter(TimeSpan.FromSeconds(20));
                try
                {
                    ClientListing listing = await GitHubSyncEngine.FetchClientListingAsync(
                        mirrorMode, customPrefix, false, null, timeout.Token).ConfigureAwait(false);
                    return listing.Mods;
                }
                catch (OperationCanceledException)
                {
                    token.ThrowIfCancellationRequested();
                    throw new IOException("核对新版分发清单超时。");
                }
            }
        }

        private async Task RecoverModsAsync(string saved)
        {
            TargetPaths target = PathResolver.ResolveTarget(txtGameDir.Text);
            if (!target.Valid || busy) return;
            recovering = true;
            cts = new CancellationTokenSource();
            CancellationToken token = cts.Token;
            SetBusy(true);
            SetProgress(0, "正在检查旧版残留…");
            try
            {
                int mirrorMode = cmbMirror.SelectedIndex;
                string customPrefix = txtCustomMirror.Text.Trim();
                var plan = await Task.Run(() => GitHubSyncEngine.InspectRecoveryAsync(
                    target.ModsDir, ct => GetRecoveryListingAsync(mirrorMode, customPrefix, ct), token), token);
                token.ThrowIfCancellationRequested();
                if (plan == null)
                {
                    SetProgress(0, "就绪");
                    return;
                }
                SwitchTab(false);
                string names = string.Join("、", new List<string>(plan.Retire.Keys).ToArray());
                AppendLog("已校验新版模组，发现旧包 " + names);
                if (config.ConfirmRecovery || !SavedTarget(saved, target) || !plan.PreviouslySynced)
                {
                    // Closing the window saves the detected path, even if the user declined it.
                    config.ConfirmRecovery = true;
                    string prompt = "请确认已关闭游戏，且下方是要修复的模组目录。\n\n" + plan.DirectoryPath
                        + "\n\n将以下旧包移入该目录的 .cs2-backup-* 备份文件夹。\n" + names + "\n\n现在备份并移出吗？";
                    if (MessageBox.Show(this, prompt, "确认清理旧版模组", MessageBoxButtons.YesNo,
                        MessageBoxIcon.Question, MessageBoxDefaultButton.Button2) != DialogResult.Yes)
                    {
                        AppendLog("已保留旧包。请确认游戏目录后再点「检查并更新」。");
                        SetProgress(0, "已跳过旧包清理");
                        return;
                    }
                }
                token.ThrowIfCancellationRequested();
                SetProgress(50, "正在备份旧包…");
                string backup = await Task.Run(() => GitHubSyncEngine.ApplyRecovery(plan, token), token);
                config.ConfirmRecovery = false;
                AppendLog("已移出 " + plan.Retire.Count + " 个旧包。备份位置 " + backup);
                cancelling = false;
                SetProgress(100, "旧包已备份，可继续检查更新");
            }
            catch (OperationCanceledException)
            {
                AppendLog("已取消旧包检查。");
                SetProgress(0, "已取消");
            }
            catch (Exception ex)
            {
                SwitchTab(false);
                AppendLog("旧包清理未完成。" + ex.Message);
                AppendLog("请关闭游戏，确认目录并处理冲突后再点「检查并更新」。");
                SetProgress(0, "旧包待处理，请查看日志");
            }
            finally
            {
                cts.Dispose();
                cts = null;
                recovering = false;
                SetBusy(false);
            }
        }

        private async Task RunSyncAsync(bool checkOnly)
        {
            if (busy) return;
            if (!checkOnly && !deferSelfUpdate && pendingSelfUpdate != null && pendingSelfUpdate.UpdateAvailable)
            {
                if (!await PromptAndRunSelfUpdateAsync(pendingSelfUpdate) || closeAfterWork || IsDisposed) return;
            }
            TargetPaths paths = PathResolver.ResolveTarget(txtGameDir.Text);
            if (!paths.Valid)
            {
                MessageBox.Show(this, paths.Message, "目录无效", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                return;
            }

            SaveConfig();
            bool syncRp = chkResourcePacks.Checked;
            int mirrorMode = cmbMirror.SelectedIndex;
            string customPrefix = txtCustomMirror.Text.Trim();

            SwitchTab(false);
            int myGen = ++syncGeneration;
            cancelling = false;
            SetBusy(true);
            cts = new CancellationTokenSource();
            SetProgressForRun(5, checkOnly ? "正在检查远端清单..." : "正在获取远端清单...", myGen);
            AppendLog((checkOnly ? "开始检查" : "开始更新") + "（" + GitHubSyncEngine.MirrorLabel(mirrorMode) + "）");

            try
            {
                var token = cts.Token;
                var listing = await Task.Run(() => GitHubSyncEngine.FetchClientListingAsync(
                    mirrorMode, customPrefix, syncRp, AppendLog, token), token);
                token.ThrowIfCancellationRequested();
                mirrorMode = listing.DownloadMirror;
                int modSpan = syncRp ? 60 : 90;
                FolderSyncResult modResult = await Task.Run(() => GitHubSyncEngine.SyncFolderAsync(
                    "客户端模组",
                    paths.ModsDir,
                    GitHubSyncEngine.ModsManifestName,
                    listing.Mods,
                    true,
                    checkOnly,
                    mirrorMode,
                    customPrefix,
                    AppendLog,
                    delegate(SyncProgress p)
                    {
                        if (!token.IsCancellationRequested)
                            SetProgressForRun(p.Percent, p.Status, myGen);
                    },
                    10,
                    modSpan,
                    token), token);

                token.ThrowIfCancellationRequested();
                FolderSyncResult rpResult = null;
                if (syncRp)
                {
                    rpResult = await Task.Run(() => GitHubSyncEngine.SyncFolderAsync(
                        "资源包",
                        paths.ResourcePacksDir,
                        GitHubSyncEngine.ResourcePackManifestName,
                        listing.Packs,
                        false,
                        checkOnly,
                        mirrorMode,
                        customPrefix,
                        AppendLog,
                        delegate(SyncProgress p)
                        {
                            if (!token.IsCancellationRequested)
                                SetProgressForRun(p.Percent, p.Status, myGen);
                        },
                        70,
                        30,
                        token), token);
                    token.ThrowIfCancellationRequested();
                }

                if (checkOnly)
                {
                    for (int i = 0; i < modResult.Details.Count; i++) AppendLog("  " + modResult.Details[i]);
                    if (rpResult != null)
                    {
                        for (int i = 0; i < rpResult.Details.Count; i++) AppendLog("  " + rpResult.Details[i]);
                    }
                    int needTotal = modResult.ToDownload + (rpResult == null ? 0 : rpResult.ToDownload);
                    int removeTotal = modResult.ToRemoveOld + (rpResult == null ? 0 : rpResult.ToRemoveOld);
                    string summary = needTotal == 0 && removeTotal == 0
                        ? "检查完成：已是最新"
                        : "检查完成：需更新 " + needTotal + " 个，待清理 " + removeTotal + " 个";
                    SetProgressForRun(100, summary, myGen);
                    AppendLog(summary);
                }
                else
                {
                    int dlTotal = modResult.Downloaded + (rpResult == null ? 0 : rpResult.Downloaded);
                    int rmTotal = modResult.RemovedOld + (rpResult == null ? 0 : rpResult.RemovedOld);
                    string summary = dlTotal == 0 && rmTotal == 0
                        ? "已是最新，无需更新"
                        : "更新完成：已更新 " + dlTotal + " 个，已清理 " + rmTotal + " 个";
                    SetProgressForRun(100, summary, myGen);
                    AppendLog(summary);
                    MessageBox.Show(this, summary + "\n\n" + paths.ModsDir, "CS2 模组更新器",
                        MessageBoxButtons.OK, MessageBoxIcon.Information);
                }
            }
            catch (OperationCanceledException)
            {
                SetProgressForRun(0, "已取消", myGen);
                AppendLog("已取消。未完成的下载已清理，已完成的目录更新予以保留。");
            }
            catch (Exception ex)
            {
                if (cts != null && cts.IsCancellationRequested)
                {
                    SetProgressForRun(0, "已取消", myGen);
                    AppendLog("已取消。未完成的下载已清理，已完成的目录更新予以保留。");
                }
                else
                {
                    SetProgressForRun(0, "更新失败", myGen);
                    AppendLog("错误：" + ex.Message);
                    MessageBox.Show(this, ex.Message, "更新失败", MessageBoxButtons.OK, MessageBoxIcon.Error);
                }
            }
            finally
            {
                syncGeneration++;
                if (cts != null)
                {
                    cts.Dispose();
                    cts = null;
                }
                SetBusy(false);
            }
        }

        private void MainForm_FormClosing(object sender, FormClosingEventArgs e)
        {
            if (selfUpdateRestarting)
            {
                SaveConfig();
                return;
            }
            if (busy && cts != null)
            {
                // SetBusy retries Close only after the directory transaction
                // has finished, including any rollback.
                e.Cancel = true;
                if (closeAfterWork) return;
                if (!recovering && !cancelling && MessageBox.Show(this,
                    "正在同步文件，确定要取消并退出吗？", "确认退出",
                    MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return;
                if (busy)
                {
                    closeAfterWork = true;
                    RequestCancel();
                    return;
                }
                e.Cancel = false; // Worker finished while the confirmation was open.
            }
            SaveConfig();
        }
    }
}
