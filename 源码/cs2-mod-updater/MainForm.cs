using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace CS2ModUpdater
{
    public sealed class BufferedPanel : Panel
    {
        public Color BorderColor { get; set; }
        public bool DrawBorder { get; set; }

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
                    e.Graphics.DrawRectangle(pen, 0, 0, Width - 1, Height - 1);
                }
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
        private DarkProgressBar progressBar;
        private Label lblStatus;
        private TextBox txtLog;
        private CancellationTokenSource cts;
        private bool busy;

        public MainForm()
        {
            using (Graphics g = CreateGraphics())
            {
                dpiScale = Math.Max(1f, g.DpiX / 96f);
            }

            config = UpdaterConfig.Load();
            string detected = PathResolver.AutoDetectGameDir(config.GameDir);
            if (!string.IsNullOrEmpty(detected)) config.GameDir = detected;

            InitializeUi();
            UpdateResolvedHint();
            UpdateMirrorInputVisibility();
            AppendLog("就绪，点击「检查并更新」即可同步。");
        }

        private int D(int px)
        {
            return (int)Math.Round(px * dpiScale);
        }

        public void CaptureScreenshot(string outputPath)
        {
            Show();
            PerformLayout();
            Application.DoEvents();
            Refresh();
            Application.DoEvents();
            using (Bitmap bmp = new Bitmap(Width, Height))
            {
                DrawToBitmap(bmp, new Rectangle(0, 0, Width, Height));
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
            int targetW = Math.Min(D(880), (int)(workArea.Width * 0.92));
            int targetH = Math.Min(D(620), (int)(workArea.Height * 0.92));
            ClientSize = new Size(targetW, targetH);
            MinimumSize = new Size(Math.Min(D(740), workArea.Width), Math.Min(D(540), workArea.Height));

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

            Label badge = new Label();
            badge.Text = "Mirage";
            badge.Font = new Font("Microsoft YaHei UI", 11.5f, FontStyle.Bold);
            badge.ForeColor = AccentGold;
            badge.AutoSize = true;
            badge.Anchor = AnchorStyles.Right;
            badge.Margin = new Padding(D(12), 0, 0, 0);
            headerLayout.Controls.Add(badge, 1, 0);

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
            body.Padding = new Padding(D(24), D(20), D(24), D(22));
            body.Margin = new Padding(0);
            body.BackColor = BgDark;
            body.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
            body.RowStyles.Add(new RowStyle(SizeType.AutoSize)); // Settings card
            body.RowStyles.Add(new RowStyle(SizeType.AutoSize)); // Buttons
            body.RowStyles.Add(new RowStyle(SizeType.AutoSize)); // Status + Progress
            body.RowStyles.Add(new RowStyle(SizeType.Percent, 100f)); // Log
            root.Controls.Add(body, 0, 2);

            // Settings Card
            BufferedPanel card = new BufferedPanel();
            card.Dock = DockStyle.Top;
            card.AutoSize = false;
            card.Height = D(190);
            card.BackColor = CardBg;
            card.BorderColor = BorderColor;
            card.DrawBorder = true;
            card.Padding = new Padding(D(20), D(16), D(20), D(14));
            card.Margin = new Padding(0, 0, 0, D(16));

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
            btnCancel.Click += delegate
            {
                if (cts != null)
                {
                    cts.Cancel();
                    AppendLog("正在取消当前任务...");
                }
            };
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

            // Log Box
            BufferedPanel logWrap = new BufferedPanel();
            logWrap.Dock = DockStyle.Fill;
            logWrap.BackColor = LogBg;
            logWrap.BorderColor = BorderColor;
            logWrap.DrawBorder = true;
            logWrap.Padding = new Padding(D(12), D(10), D(8), D(10));
            logWrap.Margin = new Padding(0);

            txtLog = new TextBox();
            txtLog.Dock = DockStyle.Fill;
            txtLog.Multiline = true;
            txtLog.ReadOnly = true;
            txtLog.ScrollBars = ScrollBars.Vertical;
            txtLog.BorderStyle = BorderStyle.None;
            txtLog.BackColor = LogBg;
            txtLog.ForeColor = Color.FromArgb(204, 214, 226);
            txtLog.Font = new Font("Microsoft YaHei UI", 10.5f, FontStyle.Regular);
            logWrap.Controls.Add(txtLog);

            body.Controls.Add(logWrap, 0, 3);

            FormClosing += MainForm_FormClosing;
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

        private void SetBusy(bool value)
        {
            busy = value;
            btnUpdate.Enabled = !value;
            btnCheck.Enabled = !value;
            btnBrowse.Enabled = !value;
            txtGameDir.Enabled = !value;
            chkResourcePacks.Enabled = !value;
            cmbMirror.Enabled = !value;
            txtCustomMirror.Enabled = !value;
            btnCancel.Enabled = value;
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
            if (InvokeRequired)
            {
                BeginInvoke(new Action<int, string>(SetProgress), pct, status);
                return;
            }
            progressBar.Value = Math.Max(0, Math.Min(100, pct));
            if (!string.IsNullOrEmpty(status)) lblStatus.Text = status;
        }

        private async Task RunSyncAsync(bool checkOnly)
        {
            if (busy) return;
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

            SetBusy(true);
            cts = new CancellationTokenSource();
            SetProgress(5, checkOnly ? "正在检查远端清单..." : "正在获取远端清单...");
            AppendLog((checkOnly ? "开始检查" : "开始更新") + "（" + GitHubSyncEngine.MirrorLabel(mirrorMode) + "）");

            try
            {
                List<RemoteEntry> modEntries = await GitHubSyncEngine.FetchRemoteEntriesAsync(
                    GitHubSyncEngine.RemoteClientMods, ".jar", AppendLog, cts.Token);
                List<RemoteEntry> rpEntries = new List<RemoteEntry>();
                if (syncRp)
                {
                    rpEntries = await GitHubSyncEngine.FetchRemoteEntriesAsync(
                        GitHubSyncEngine.RemoteResourcePacks, ".zip", AppendLog, cts.Token);
                }

                int modSpan = syncRp ? 60 : 90;
                FolderSyncResult modResult = await GitHubSyncEngine.SyncFolderAsync(
                    "客户端模组",
                    paths.ModsDir,
                    GitHubSyncEngine.ModsManifestName,
                    modEntries,
                    true,
                    checkOnly,
                    mirrorMode,
                    customPrefix,
                    AppendLog,
                    delegate(SyncProgress p) { SetProgress(p.Percent, p.Status); },
                    10,
                    modSpan,
                    cts.Token);

                FolderSyncResult rpResult = null;
                if (syncRp)
                {
                    rpResult = await GitHubSyncEngine.SyncFolderAsync(
                        "资源包",
                        paths.ResourcePacksDir,
                        GitHubSyncEngine.ResourcePackManifestName,
                        rpEntries,
                        false,
                        checkOnly,
                        mirrorMode,
                        customPrefix,
                        AppendLog,
                        delegate(SyncProgress p) { SetProgress(p.Percent, p.Status); },
                        70,
                        30,
                        cts.Token);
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
                    SetProgress(100, summary);
                    AppendLog(summary);
                }
                else
                {
                    int dlTotal = modResult.Downloaded + (rpResult == null ? 0 : rpResult.Downloaded);
                    int rmTotal = modResult.RemovedOld + (rpResult == null ? 0 : rpResult.RemovedOld);
                    string summary = dlTotal == 0 && rmTotal == 0
                        ? "已是最新，无需更新"
                        : "更新完成：已更新 " + dlTotal + " 个，已清理 " + rmTotal + " 个";
                    SetProgress(100, summary);
                    AppendLog(summary);
                    MessageBox.Show(this, summary + "\n\n" + paths.ModsDir, "CS2 模组更新器",
                        MessageBoxButtons.OK, MessageBoxIcon.Information);
                }
            }
            catch (OperationCanceledException)
            {
                SetProgress(0, "已取消");
                AppendLog("已取消");
            }
            catch (Exception ex)
            {
                SetProgress(0, "更新失败");
                AppendLog("错误：" + ex.Message);
                MessageBox.Show(this, ex.Message, "更新失败", MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
            finally
            {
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
            if (busy && cts != null)
            {
                DialogResult dr = MessageBox.Show(this, "正在同步文件，确定要取消并退出吗？", "确认退出",
                    MessageBoxButtons.YesNo, MessageBoxIcon.Question);
                if (dr != DialogResult.Yes)
                {
                    e.Cancel = true;
                    return;
                }
                cts.Cancel();
            }
            SaveConfig();
        }
    }
}
