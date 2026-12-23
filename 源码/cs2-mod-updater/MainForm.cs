using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace CS2ModUpdater
{
    public sealed class MainForm : Form
    {
        private static readonly Color BgDark = Color.FromArgb(20, 24, 31);
        private static readonly Color CardBg = Color.FromArgb(30, 37, 48);
        private static readonly Color InputBg = Color.FromArgb(41, 50, 65);
        private static readonly Color BorderColor = Color.FromArgb(56, 68, 86);
        private static readonly Color AccentGold = Color.FromArgb(232, 155, 45);
        private static readonly Color AccentGoldHover = Color.FromArgb(245, 173, 66);
        private static readonly Color TextMain = Color.FromArgb(228, 234, 242);
        private static readonly Color TextMuted = Color.FromArgb(148, 162, 180);
        private static readonly Color OkGreen = Color.FromArgb(88, 204, 130);
        private static readonly Color ErrRed = Color.FromArgb(238, 102, 102);

        private readonly UpdaterConfig config;
        private TextBox txtGameDir;
        private Label lblResolved;
        private CheckBox chkResourcePacks;
        private ComboBox cmbMirror;
        private Label lblCustomMirror;
        private TextBox txtCustomMirror;
        private Button btnUpdate;
        private Button btnCheck;
        private Button btnOpenMods;
        private Button btnCancel;
        private Button btnBrowse;
        private ProgressBar progressBar;
        private Label lblStatus;
        private TextBox txtLog;
        private CancellationTokenSource cts;
        private bool busy;

        public MainForm()
        {
            config = UpdaterConfig.Load();
            string detected = PathResolver.AutoDetectGameDir(config.GameDir);
            if (!string.IsNullOrEmpty(detected)) config.GameDir = detected;

            InitializeUi();
            UpdateResolvedHint();
            UpdateMirrorInputVisibility();
            AppendLog("就绪。数据源：" + GitHubSyncEngine.RepoOwner + "/" + GitHubSyncEngine.RepoName + " (" + GitHubSyncEngine.Branch + ")");
            AppendLog("默认同步：客户端模组 + 资源包（保留你的第三方模组与资源包）。");
        }

        private void InitializeUi()
        {
            Text = "CS2 模组更新器 · Mirage";
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(700, 520);
            MinimumSize = new Size(640, 480);
            BackColor = BgDark;
            ForeColor = TextMain;
            Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Regular);
            MaximizeBox = false;

            // Header
            Panel header = new Panel();
            header.Dock = DockStyle.Top;
            header.Height = 68;
            header.BackColor = Color.FromArgb(15, 19, 25);

            Panel goldBar = new Panel();
            goldBar.Dock = DockStyle.Bottom;
            goldBar.Height = 2;
            goldBar.BackColor = AccentGold;
            header.Controls.Add(goldBar);

            Label title = new Label();
            title.Text = "CS2 模组更新器";
            title.Font = new Font("Microsoft YaHei UI", 16f, FontStyle.Bold);
            title.ForeColor = TextMain;
            title.AutoSize = true;
            title.Location = new Point(22, 12);
            header.Controls.Add(title);

            Label subtitle = new Label();
            subtitle.Text = "Mirage 客户端模组 & 资源包增量同步工具 · 无需 Git / PowerShell";
            subtitle.Font = new Font("Microsoft YaHei UI", 8.8f, FontStyle.Regular);
            subtitle.ForeColor = TextMuted;
            subtitle.AutoSize = true;
            subtitle.Location = new Point(24, 43);
            header.Controls.Add(subtitle);

            Controls.Add(header);

            // Settings Card
            Panel card = new Panel();
            card.BackColor = CardBg;
            card.Location = new Point(20, 84);
            card.Size = new Size(660, 146);
            card.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;
            card.Paint += delegate(object s, PaintEventArgs e)
            {
                using (Pen pen = new Pen(BorderColor))
                {
                    e.Graphics.DrawRectangle(pen, 0, 0, card.Width - 1, card.Height - 1);
                }
            };

            Label lblDir = new Label();
            lblDir.Text = "游戏目录（支持 .minecraft / 版本根目录 / mods 目录）：";
            lblDir.ForeColor = TextMuted;
            lblDir.AutoSize = true;
            lblDir.Location = new Point(16, 12);
            card.Controls.Add(lblDir);

            txtGameDir = new TextBox();
            txtGameDir.Location = new Point(16, 34);
            txtGameDir.Size = new Size(534, 26);
            txtGameDir.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;
            txtGameDir.BackColor = InputBg;
            txtGameDir.ForeColor = TextMain;
            txtGameDir.BorderStyle = BorderStyle.FixedSingle;
            txtGameDir.Text = config.GameDir;
            txtGameDir.TextChanged += delegate
            {
                UpdateResolvedHint();
            };
            card.Controls.Add(txtGameDir);

            btnBrowse = CreateSecondaryButton("浏览...", new Point(560, 32), new Size(84, 28));
            btnBrowse.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnBrowse.Click += BtnBrowse_Click;
            card.Controls.Add(btnBrowse);

            lblResolved = new Label();
            lblResolved.Location = new Point(16, 65);
            lblResolved.Size = new Size(628, 19);
            lblResolved.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;
            lblResolved.Font = new Font("Microsoft YaHei UI", 8.5f, FontStyle.Regular);
            lblResolved.ForeColor = OkGreen;
            card.Controls.Add(lblResolved);

            chkResourcePacks = new CheckBox();
            chkResourcePacks.Text = "同时同步客户端资源包（cs2_bomb_resourcepack、Icebreaker-Voice-Pack）";
            chkResourcePacks.AutoSize = true;
            chkResourcePacks.Location = new Point(16, 90);
            chkResourcePacks.ForeColor = TextMain;
            chkResourcePacks.Checked = config.SyncResourcePacks;
            card.Controls.Add(chkResourcePacks);

            Label lblMirror = new Label();
            lblMirror.Text = "下载线路：";
            lblMirror.AutoSize = true;
            lblMirror.Location = new Point(16, 117);
            lblMirror.ForeColor = TextMuted;
            card.Controls.Add(lblMirror);

            cmbMirror = new ComboBox();
            cmbMirror.DropDownStyle = ComboBoxStyle.DropDownList;
            cmbMirror.BackColor = InputBg;
            cmbMirror.ForeColor = TextMain;
            cmbMirror.Location = new Point(86, 114);
            cmbMirror.Size = new Size(160, 24);
            cmbMirror.Items.AddRange(new object[]
            {
                "GitHub 直连",
                "ghfast.top 加速",
                "gh-proxy.com 加速",
                "自定义镜像前缀"
            });
            cmbMirror.SelectedIndex = Math.Max(0, Math.Min(3, config.MirrorMode));
            cmbMirror.SelectedIndexChanged += delegate { UpdateMirrorInputVisibility(); };
            card.Controls.Add(cmbMirror);

            lblCustomMirror = new Label();
            lblCustomMirror.Text = "前缀：";
            lblCustomMirror.AutoSize = true;
            lblCustomMirror.Location = new Point(260, 117);
            lblCustomMirror.ForeColor = TextMuted;
            card.Controls.Add(lblCustomMirror);

            txtCustomMirror = new TextBox();
            txtCustomMirror.Location = new Point(304, 114);
            txtCustomMirror.Size = new Size(340, 24);
            txtCustomMirror.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;
            txtCustomMirror.BackColor = InputBg;
            txtCustomMirror.ForeColor = TextMain;
            txtCustomMirror.BorderStyle = BorderStyle.FixedSingle;
            txtCustomMirror.Text = config.CustomMirrorPrefix;
            card.Controls.Add(txtCustomMirror);

            Controls.Add(card);

            // Action Buttons
            btnUpdate = new Button();
            btnUpdate.Text = "检查并更新";
            btnUpdate.Location = new Point(20, 244);
            btnUpdate.Size = new Size(150, 38);
            btnUpdate.BackColor = AccentGold;
            btnUpdate.ForeColor = Color.FromArgb(18, 22, 28);
            btnUpdate.FlatStyle = FlatStyle.Flat;
            btnUpdate.FlatAppearance.BorderSize = 0;
            btnUpdate.FlatAppearance.MouseOverBackColor = AccentGoldHover;
            btnUpdate.Font = new Font("Microsoft YaHei UI", 10.5f, FontStyle.Bold);
            btnUpdate.Cursor = Cursors.Hand;
            btnUpdate.Click += async delegate { await RunSyncAsync(false); };
            Controls.Add(btnUpdate);

            btnCheck = CreateSecondaryButton("仅检查更新", new Point(182, 244), new Size(124, 38));
            btnCheck.Click += async delegate { await RunSyncAsync(true); };
            Controls.Add(btnCheck);

            btnOpenMods = CreateSecondaryButton("打开 mods 目录", new Point(318, 244), new Size(132, 38));
            btnOpenMods.Click += BtnOpenMods_Click;
            Controls.Add(btnOpenMods);

            btnCancel = CreateSecondaryButton("取消", new Point(596, 244), new Size(84, 38));
            btnCancel.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnCancel.Enabled = false;
            btnCancel.Click += delegate
            {
                if (cts != null)
                {
                    cts.Cancel();
                    AppendLog("正在取消当前任务...");
                }
            };
            Controls.Add(btnCancel);

            // Status + Progress
            lblStatus = new Label();
            lblStatus.Text = "等待操作";
            lblStatus.Location = new Point(20, 294);
            lblStatus.Size = new Size(660, 20);
            lblStatus.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;
            lblStatus.ForeColor = TextMuted;
            Controls.Add(lblStatus);

            progressBar = new ProgressBar();
            progressBar.Location = new Point(20, 316);
            progressBar.Size = new Size(660, 14);
            progressBar.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;
            progressBar.Minimum = 0;
            progressBar.Maximum = 100;
            progressBar.Style = ProgressBarStyle.Continuous;
            Controls.Add(progressBar);

            // Log Box
            txtLog = new TextBox();
            txtLog.Location = new Point(20, 342);
            txtLog.Size = new Size(660, 160);
            txtLog.Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right;
            txtLog.Multiline = true;
            txtLog.ReadOnly = true;
            txtLog.ScrollBars = ScrollBars.Vertical;
            txtLog.BackColor = Color.FromArgb(14, 17, 22);
            txtLog.ForeColor = Color.FromArgb(204, 214, 226);
            txtLog.BorderStyle = BorderStyle.FixedSingle;
            txtLog.Font = new Font("Consolas", 9.0f, FontStyle.Regular);
            Controls.Add(txtLog);

            FormClosing += MainForm_FormClosing;
        }

        private Button CreateSecondaryButton(string text, Point loc, Size size)
        {
            Button btn = new Button();
            btn.Text = text;
            btn.Location = loc;
            btn.Size = size;
            btn.BackColor = CardBg;
            btn.ForeColor = TextMain;
            btn.FlatStyle = FlatStyle.Flat;
            btn.FlatAppearance.BorderColor = BorderColor;
            btn.FlatAppearance.BorderSize = 1;
            btn.FlatAppearance.MouseOverBackColor = InputBg;
            btn.Cursor = Cursors.Hand;
            return btn;
        }

        private void UpdateMirrorInputVisibility()
        {
            bool showCustom = cmbMirror.SelectedIndex == 3;
            lblCustomMirror.Visible = showCustom;
            txtCustomMirror.Visible = showCustom;
        }

        private void UpdateResolvedHint()
        {
            TargetPaths paths = PathResolver.ResolveTarget(txtGameDir.Text);
            if (paths.Valid)
            {
                lblResolved.ForeColor = OkGreen;
                lblResolved.Text = paths.Message + " -> mods: " + paths.ModsDir;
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
                dialog.Description = "选择游戏版本目录（或 .minecraft / mods 目录）";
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
            AppendLog((checkOnly ? "开始检查" : "开始更新") + "（线路：" + GitHubSyncEngine.MirrorLabel(mirrorMode) + "）...");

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
                        ? "检查完成：所有文件均已是最新！"
                        : "检查完成：需更新 " + needTotal + " 个文件，待清理旧版 " + removeTotal + " 个。";
                    SetProgress(100, summary);
                    AppendLog(summary);
                }
                else
                {
                    int dlTotal = modResult.Downloaded + (rpResult == null ? 0 : rpResult.Downloaded);
                    int rmTotal = modResult.RemovedOld + (rpResult == null ? 0 : rpResult.RemovedOld);
                    string summary = dlTotal == 0 && rmTotal == 0
                        ? "已是最新状态，无需更新。"
                        : "更新完成：已更新 " + dlTotal + " 个文件，已清理旧版 " + rmTotal + " 个。";
                    SetProgress(100, summary);
                    AppendLog(summary);
                    MessageBox.Show(this, summary + "\n\n模组目录：" + paths.ModsDir, "CS2 模组更新器",
                        MessageBoxButtons.OK, MessageBoxIcon.Information);
                }
            }
            catch (OperationCanceledException)
            {
                SetProgress(0, "已取消");
                AppendLog("操作已取消。");
            }
            catch (Exception ex)
            {
                SetProgress(0, "发生错误");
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
