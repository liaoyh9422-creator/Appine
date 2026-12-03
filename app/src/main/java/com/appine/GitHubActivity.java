package com.appine;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.appine.github.GitHubManager;
import com.appine.ui.UiTheme;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * GitHub through the Ubuntu rootfs: install gh, sign in with the browser or a token, show the
 * account, configure git and list/clone repositories. Laid out like AntiGem's GitHub screen.
 */
public class GitHubActivity extends Activity {
    private static final int REPO_PAGE = 30;

    private GitHubManager github;
    private GitHubManager.Listener listener;

    private View ghIconBox;
    private ImageView ghIcon;
    private ImageView ghAvatar;
    private TextView ghPlan;
    private TextView statusTitle;
    private TextView statusSub;
    private ImageView btnRefresh;
    private ProgressBar refreshProgress;
    private TextView message;

    private LinearLayout installCard;
    private TextView installBadge;
    private TextView installHint;
    private TextView btnInstall;
    private ProgressBar installProgress;
    private TextView installLog;
    private TextView installError;

    private LinearLayout signInCard;
    private TextView signInBadge;
    private TextView ghVersion;
    private TextView authProblem;
    private TextView loginStatus;
    private TextView loginCode;
    private TextView codeLabel;
    private TextView btnOpenLogin;
    private TextView btnCancelLogin;
    private TextView btnBrowserLogin;
    private TextView btnTokenToggle;
    private LinearLayout tokenLogin;
    private EditText tokenField;
    private ProgressBar loginProgress;

    private LinearLayout accountCard;
    private LinearLayout accountRows;
    private LinearLayout accountBusyRow;
    private TextView accountBusyText;
    private TextView btnOpenProfile;
    private TextView btnLogout;

    private LinearLayout gitCard;
    private View gitHelperRow;
    private LinearLayout gitIdentitySection;
    private TextView gitMissing;
    private ImageView gitHelperIcon;
    private TextView gitHelperState;
    private TextView gitHint;
    private TextView btnSetupGit;
    private TextView gitIdentityHint;
    private TextView gitNoreply;
    private EditText gitName;
    private EditText gitEmail;
    private TextView btnSaveIdentity;

    private LinearLayout reposCard;
    private TextView reposTitle;
    private ImageView btnReposRefresh;
    private ProgressBar reposProgress;
    private TextView reposError;
    private EditText repoSearch;
    private TextView reposEmpty;
    private LinearLayout repoList;
    private TextView btnShowMore;

    private boolean tokenOpen;
    private int shownRepos = REPO_PAGE;
    private String renderedGitName = "";
    private String renderedGitEmail = "";
    private boolean reposRequested;
    private String loadedAvatarUrl;
    private String loadingAvatarUrl;
    private final java.util.concurrent.ExecutorService imageLoader =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiTheme.setupImmersiveStatusBar(this);
        setContentView(R.layout.activity_github);
        github = GitHubManager.get(this);

        bindViews();
        styleViews();
        bindActions();

        listener = this::render;
        if (github.getState().ghInstalled == null) github.refresh(true);
        render(github.getState());
    }

    @Override
    protected void onStart() {
        super.onStart();
        github.addListener(listener);
    }

    @Override
    protected void onStop() {
        github.removeListener(listener);
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render(github.getState());
    }

    @Override
    protected void onDestroy() {
        imageLoader.shutdownNow();
        super.onDestroy();
    }

    private void bindViews() {
        ghIconBox = findViewById(R.id.gh_icon_box);
        ghIcon = findViewById(R.id.gh_icon);
        ghAvatar = findViewById(R.id.gh_avatar);
        ghPlan = findViewById(R.id.tv_gh_plan);
        statusTitle = findViewById(R.id.tv_gh_status_title);
        statusSub = findViewById(R.id.tv_gh_status_sub);
        btnRefresh = findViewById(R.id.btn_gh_refresh);
        refreshProgress = findViewById(R.id.pb_gh_refresh);
        message = findViewById(R.id.tv_gh_message);

        installCard = findViewById(R.id.gh_install_card);
        installBadge = findViewById(R.id.tv_install_badge);
        installHint = findViewById(R.id.tv_install_hint);
        btnInstall = findViewById(R.id.btn_install_gh);
        installProgress = findViewById(R.id.pb_install_gh);
        installLog = findViewById(R.id.tv_install_log);
        installError = findViewById(R.id.tv_install_error);

        signInCard = findViewById(R.id.gh_signin_card);
        signInBadge = findViewById(R.id.tv_signin_badge);
        ghVersion = findViewById(R.id.tv_gh_version);
        authProblem = findViewById(R.id.tv_auth_problem);
        loginStatus = findViewById(R.id.tv_login_status);
        loginCode = findViewById(R.id.tv_login_code);
        codeLabel = findViewById(R.id.tv_code_label);
        btnOpenLogin = findViewById(R.id.btn_open_login);
        btnCancelLogin = findViewById(R.id.btn_cancel_login);
        btnBrowserLogin = findViewById(R.id.btn_browser_login);
        btnTokenToggle = findViewById(R.id.btn_token_toggle);
        tokenLogin = findViewById(R.id.token_login);
        tokenField = findViewById(R.id.et_gh_token);
        loginProgress = findViewById(R.id.pb_login);

        accountCard = findViewById(R.id.gh_account_card);
        accountRows = findViewById(R.id.gh_account_rows);
        accountBusyRow = findViewById(R.id.account_busy_row);
        accountBusyText = findViewById(R.id.tv_account_busy);
        btnOpenProfile = findViewById(R.id.btn_open_profile);
        btnLogout = findViewById(R.id.btn_logout);

        gitCard = findViewById(R.id.gh_git_card);
        gitHelperRow = findViewById(R.id.git_helper_row);
        gitIdentitySection = findViewById(R.id.git_identity_section);
        gitMissing = findViewById(R.id.tv_git_missing);
        gitHelperIcon = findViewById(R.id.check_git_helper_icon);
        gitHelperState = findViewById(R.id.check_git_helper_state);
        gitHint = findViewById(R.id.tv_git_hint);
        btnSetupGit = findViewById(R.id.btn_setup_git);
        gitIdentityHint = findViewById(R.id.tv_git_identity_hint);
        gitNoreply = findViewById(R.id.tv_git_noreply);
        gitName = findViewById(R.id.et_git_name);
        gitEmail = findViewById(R.id.et_git_email);
        btnSaveIdentity = findViewById(R.id.btn_save_identity);

        reposCard = findViewById(R.id.gh_repos_card);
        reposTitle = findViewById(R.id.tv_repos_title);
        btnReposRefresh = findViewById(R.id.btn_repos_refresh);
        reposProgress = findViewById(R.id.pb_repos);
        reposError = findViewById(R.id.tv_repos_error);
        repoSearch = findViewById(R.id.et_repo_search);
        reposEmpty = findViewById(R.id.tv_repos_empty);
        repoList = findViewById(R.id.ll_repos);
        btnShowMore = findViewById(R.id.btn_show_more_repos);
    }

    private void styleViews() {
        findViewById(R.id.btn_github_back).setOnClickListener(v -> finish());
        stylePrimary(btnInstall);
        stylePrimary(btnBrowserLogin);
        stylePrimary(btnOpenLogin);
        stylePrimary(btnSaveIdentity);
        styleLink(btnCancelLogin);
        styleSecondary(btnTokenToggle);
        styleSecondary(btnSetupGit);
        styleSecondary(btnOpenProfile);
        styleLink(btnTokenToggle);
        styleLink(findViewById(R.id.btn_create_token));
        styleLink(btnShowMore);
        styleEdit(tokenField);
        styleEdit(gitName);
        styleEdit(gitEmail);
        styleEdit(repoSearch);
        tokenField.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        styleMono(installLog);
        styleMono(loginCode);
        icon(repoSearch, R.drawable.ic_search, UiTheme.C_DIM);
        repoSearch.setCompoundDrawablePadding(UiTheme.dp(this, 8));
        repoSearch.setPadding(UiTheme.dp(this, 36), repoSearch.getPaddingTop(),
                repoSearch.getPaddingRight(), repoSearch.getPaddingBottom());
        icon(btnBrowserLogin, R.drawable.ic_login, "#FFFFFF");
        icon(btnOpenLogin, R.drawable.ic_open_browser, "#FFFFFF");
        ghAvatar.setBackgroundResource(R.drawable.bg_circle_surface);
        ghAvatar.setClipToOutline(true);
        TextView signed = findViewById(R.id.tv_signed_badge);
        signed.setBackground(UiTheme.roundRect(this, UiTheme.C_GREEN_BG, null, 0, 5));
    }

    private void bindActions() {
        btnRefresh.setOnClickListener(v -> {
            github.refresh(false);
            toast("正在刷新");
        });
        btnInstall.setOnClickListener(v -> github.installGh());
        btnBrowserLogin.setOnClickListener(v -> github.startBrowserLogin());
        btnCancelLogin.setOnClickListener(v -> github.cancelLogin());
        btnOpenLogin.setOnClickListener(v -> {
            GitHubManager.Login login = github.getState().login;
            if (login.kind == GitHubManager.Login.Kind.WAITING_FOR_BROWSER) {
                copy("GitHub 验证码", login.code);
                openUrl(login.url == null ? "https://github.com/login/device" : login.url);
            }
        });
        btnTokenToggle.setOnClickListener(v -> {
            tokenOpen = !tokenOpen;
            render(github.getState());
        });
        findViewById(R.id.btn_create_token).setOnClickListener(v ->
                openUrl(GitHubManager.TOKEN_URL));
        findViewById(R.id.btn_token_login).setOnClickListener(v -> {
            github.loginWithToken(tokenField.getText().toString());
            tokenField.setText("");
        });
        btnOpenProfile.setOnClickListener(v -> {
            GitHubManager.Account account = github.getState().account;
            openUrl(account == null ? "https://github.com" : account.htmlUrl);
        });
        btnLogout.setOnClickListener(v -> confirmLogout());
        btnSetupGit.setOnClickListener(v -> github.setupGit());
        btnSaveIdentity.setOnClickListener(v -> github.setGitIdentity(
                gitName.getText().toString(), gitEmail.getText().toString()));
        btnReposRefresh.setOnClickListener(v -> github.loadRepos());
        btnShowMore.setOnClickListener(v -> {
            shownRepos += REPO_PAGE;
            renderRepos(github.getState());
        });
        repoSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                shownRepos = REPO_PAGE;
                renderRepos(github.getState());
            }
        });
    }

    private void render(GitHubManager.State state) {
        boolean installed = Boolean.TRUE.equals(state.ghInstalled);
        GitHubManager.Account account = state.account;

        if (account != null) {
            boolean avatar = showAvatar(account.avatarUrl);
            if (!avatar) setStatusIcon(R.drawable.ic_account, UiTheme.C_GREEN, R.drawable.bg_circle_green);
            statusTitle.setText(account.name == null || account.name.isEmpty() ? account.login : account.name);
            statusSub.setText("@" + account.login);
            if (account.plan != null && !account.plan.isEmpty()) {
                ghPlan.setText(account.plan.toUpperCase());
                ghPlan.setBackground(UiTheme.roundRect(this, UiTheme.C_GREEN_BG, null, 0, 5));
                ghPlan.setVisibility(View.VISIBLE);
            } else {
                ghPlan.setVisibility(View.GONE);
            }
        } else if (state.signedIn) {
            setStatusIcon(R.drawable.ic_account, UiTheme.C_GREEN, R.drawable.bg_circle_green);
            statusTitle.setText("已登录");
            statusSub.setText(state.accountError == null ? "正在读取账号…" : state.accountError);
            ghPlan.setVisibility(View.GONE);
        } else if (state.ghInstalled == null) {
            setStatusIcon(R.drawable.ic_github, UiTheme.C_BLUE, R.drawable.bg_circle_blue);
            statusTitle.setText("GitHub");
            statusSub.setText("正在检查 Ubuntu 里的 gh");
            ghPlan.setVisibility(View.GONE);
        } else if (!installed) {
            setStatusIcon(R.drawable.ic_download, UiTheme.C_YELLOW, R.drawable.bg_circle_yellow);
            statusTitle.setText("gh 未安装");
            statusSub.setText("在 Ubuntu 里安装 GitHub CLI");
            ghPlan.setVisibility(View.GONE);
        } else {
            setStatusIcon(R.drawable.ic_github, UiTheme.C_YELLOW, R.drawable.bg_circle_yellow);
            statusTitle.setText("未登录");
            statusSub.setText("用浏览器或令牌登录 GitHub");
            ghPlan.setVisibility(View.GONE);
        }
        btnRefresh.setEnabled(!state.refreshing);
        btnRefresh.setVisibility(state.refreshing ? View.GONE : View.VISIBLE);
        refreshProgress.setVisibility(state.refreshing ? View.VISIBLE : View.GONE);

        if (state.message == null || state.message.isEmpty()) {
            message.setVisibility(View.GONE);
        } else {
            message.setVisibility(View.VISIBLE);
            message.setText(state.message);
            message.setTextColor(Color.parseColor(state.isError ? UiTheme.C_RED : UiTheme.C_GREEN));
            message.setBackground(UiTheme.roundRect(this,
                    state.isError ? UiTheme.C_RED_BG : UiTheme.C_GREEN_BG,
                    state.isError ? UiTheme.C_RED : UiTheme.C_GREEN, 1, 8));
        }

        boolean showInstall = state.installing || Boolean.FALSE.equals(state.ghInstalled);
        installCard.setVisibility(showInstall ? View.VISIBLE : View.GONE);
        if (showInstall) renderInstall(state);

        boolean showSignIn = installed && !state.signedIn;
        signInCard.setVisibility(showSignIn ? View.VISIBLE : View.GONE);
        if (showSignIn) renderSignIn(state);

        accountCard.setVisibility(state.signedIn ? View.VISIBLE : View.GONE);
        gitCard.setVisibility(state.signedIn ? View.VISIBLE : View.GONE);
        reposCard.setVisibility(state.signedIn ? View.VISIBLE : View.GONE);
        if (state.signedIn) {
            renderAccount(state);
            renderGit(state);
            renderRepos(state);
            if (!state.reposLoaded && !state.reposLoading && !reposRequested) {
                reposRequested = true;
                github.loadRepos();
            }
        } else {
            reposRequested = false;
        }
    }

    private void renderInstall(GitHubManager.State state) {
        if (state.installing) {
            installBadge.setVisibility(View.GONE);
            installHint.setText("正在 Ubuntu 里安装 gh…");
            btnInstall.setVisibility(View.GONE);
            installProgress.setVisibility(View.VISIBLE);
        } else if (Boolean.FALSE.equals(state.ghInstalled)) {
            installBadge.setVisibility(View.GONE);
            installHint.setText(state.installError == null
                    ? "在 Ubuntu 里安装 GitHub CLI（同时装好 git）。"
                    : state.installError);
            btnInstall.setVisibility(View.VISIBLE);
            btnInstall.setText(state.installError == null ? "安装 gh" : "重新安装");
            installProgress.setVisibility(View.GONE);
        } else {
            installCard.setVisibility(View.GONE);
        }
        if (state.installing || !state.installLog.isEmpty()) {
            installLog.setVisibility(View.VISIBLE);
            installLog.setText(joinLast(state.installLog, 12));
        } else {
            installLog.setVisibility(View.GONE);
        }
        if (state.installError != null) {
            installError.setVisibility(View.VISIBLE);
            installError.setText(state.installError);
        } else {
            installError.setVisibility(View.GONE);
        }
    }

    private void renderSignIn(GitHubManager.State state) {
        signInBadge.setVisibility(View.GONE);
        if (state.ghVersion != null) {
            ghVersion.setVisibility(View.VISIBLE);
            ghVersion.setText(state.ghVersion);
        } else {
            ghVersion.setVisibility(View.GONE);
        }
        if (state.authProblem == null || state.authProblem.isEmpty()) {
            authProblem.setVisibility(View.GONE);
        } else {
            authProblem.setVisibility(View.VISIBLE);
            authProblem.setText(state.authProblem);
        }

        GitHubManager.Login login = state.login;
        boolean idle = login.kind == GitHubManager.Login.Kind.IDLE
                || login.kind == GitHubManager.Login.Kind.FAILED;
        btnBrowserLogin.setVisibility(idle ? View.VISIBLE : View.GONE);
        btnTokenToggle.setVisibility(idle ? View.VISIBLE : View.GONE);
        tokenLogin.setVisibility(idle && tokenOpen ? View.VISIBLE : View.GONE);
        btnTokenToggle.setText(tokenOpen ? "隐藏令牌登录" : "改用个人访问令牌登录");
        boolean canCancel = login.kind == GitHubManager.Login.Kind.STARTING
                || login.kind == GitHubManager.Login.Kind.WAITING_FOR_BROWSER;
        btnCancelLogin.setVisibility(canCancel ? View.VISIBLE : View.GONE);
        boolean waiting = login.kind == GitHubManager.Login.Kind.WAITING_FOR_BROWSER;
        btnOpenLogin.setVisibility(waiting ? View.VISIBLE : View.GONE);
        loginCode.setVisibility(waiting ? View.VISIBLE : View.GONE);
        codeLabel.setVisibility(waiting ? View.VISIBLE : View.GONE);
        if (waiting) {
            loginCode.setText(login.code);
        }

        String text;
        String color = UiTheme.C_DIM;
        switch (login.kind) {
            case STARTING:
                text = "正在向 GitHub 申请登录码…";
                color = UiTheme.C_BLUE;
                break;
            case WAITING_FOR_BROWSER:
                text = "在浏览器输入上面的验证码，然后回到这里等待完成。";
                color = UiTheme.C_BLUE;
                break;
            case FINISHING:
                text = "正在完成登录并配置 git…";
                color = UiTheme.C_BLUE;
                break;
            case FAILED:
                text = login.message;
                color = UiTheme.C_RED;
                break;
            case IDLE:
            default:
                text = "用浏览器登录会显示一次性验证码。也可以使用个人访问令牌。";
                break;
        }
        loginStatus.setText(text);
        loginStatus.setTextColor(Color.parseColor(color));
        if (login.kind == GitHubManager.Login.Kind.FAILED) {
            loginStatus.setBackground(UiTheme.roundRect(this, UiTheme.C_RED_BG, UiTheme.C_RED, 1, 8));
            loginStatus.setPadding(UiTheme.dp(this, 12), UiTheme.dp(this, 10),
                    UiTheme.dp(this, 12), UiTheme.dp(this, 10));
        } else {
            loginStatus.setBackground(null);
            loginStatus.setPadding(0, 0, 0, 0);
        }
        boolean busy = login.kind == GitHubManager.Login.Kind.STARTING
                || login.kind == GitHubManager.Login.Kind.FINISHING;
        loginProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (login.kind == GitHubManager.Login.Kind.WAITING_FOR_BROWSER) {
            loginCode.setBackground(UiTheme.roundRect(this,
                    UiTheme.C_BLUE_BG, UiTheme.C_BLUE, 1, 10));
        }
    }

    private void renderAccount(GitHubManager.State state) {
        accountRows.removeAllViews();
        GitHubManager.Account account = state.account;
        if (account == null) {
            addDetail("账号", state.accountError == null ? "正在读取 GitHub 账号…" : state.accountError, false, true);
            btnOpenProfile.setVisibility(View.GONE);
        } else {
            btnOpenProfile.setVisibility(View.VISIBLE);
            if (account.bio != null) addText(account.bio);
            addDetail("用户名", account.login, true, false);
            addDetail("名称", account.name, false, false);
            addDetail("邮箱", account.email == null ? "私密" : account.email, false, false);
            addDetail("公司", account.company, false, false);
            addDetail("位置", account.location, false, false);
            addDetail("网站", account.blog, false, false);
            addDetail("仓库", account.publicRepos + " 公开"
                    + (account.privateRepos == null ? "" : " · " + account.privateRepos + " 私有"), false, false);
            addDetail("关注者", account.followers + " 关注者 · " + account.following + " 正在关注", false, false);
            addDetail("加入时间", account.createdAt == null ? null : account.createdAt.substring(0,
                    Math.min(10, account.createdAt.length())), false, false);
            addDivider();
            addDetail("令牌权限", state.scopes, true, false);
            addDetail("令牌来源", state.tokenSource, true, false);
            addDetail("Git 协议", state.gitProtocol, true, false);
            addDetail("GitHub CLI", state.ghVersion == null ? null
                    : state.ghVersion.replace("gh version ", "").split(" ")[0], true, false);
            addDetail("运行位置", "这台手机（Ubuntu）", false, false);
        }
        if (state.busy != null && !state.busy.isEmpty()) {
            accountBusyRow.setVisibility(View.VISIBLE);
            accountBusyText.setText(state.busy);
        } else {
            accountBusyRow.setVisibility(View.GONE);
        }
    }

    private void renderGit(GitHubManager.State state) {
        if (!state.gitInstalled) {
            gitMissing.setVisibility(View.VISIBLE);
            gitMissing.setText("Ubuntu 里没有 git。先在终端运行 apt-get install git。");
            gitHelperRow.setVisibility(View.GONE);
            gitHint.setVisibility(View.GONE);
            btnSetupGit.setVisibility(View.GONE);
            gitIdentitySection.setVisibility(View.GONE);
            return;
        }
        gitMissing.setVisibility(View.GONE);
        gitHelperRow.setVisibility(View.VISIBLE);
        gitHint.setVisibility(View.VISIBLE);
        gitIdentitySection.setVisibility(View.VISIBLE);
        gitHelperIcon.setImageResource(state.gitCredentialHelper
                ? R.drawable.ic_check_circle : R.drawable.ic_radio_unchecked);
        gitHelperIcon.setColorFilter(Color.parseColor(state.gitCredentialHelper
                ? UiTheme.C_GREEN : UiTheme.C_DIM));
        gitHelperState.setText(state.gitCredentialHelper ? "已配置" : "未配置");
        gitHelperState.setTextColor(Color.parseColor(state.gitCredentialHelper ? UiTheme.C_GREEN : UiTheme.C_DIM));
        gitHint.setText(state.gitCredentialHelper
                ? "git clone / pull / push 会使用你的 GitHub 登录，终端和 Agent 都一样。"
                : "没有配置时，git push 会要求输入用户名和密码。");
        btnSetupGit.setVisibility(state.gitCredentialHelper ? View.GONE : View.VISIBLE);

        if (!state.gitInstalled) {
            gitIdentityHint.setText("Ubuntu 里没有 git，请先在终端运行 apt-get install git。");
            gitIdentityHint.setTextColor(Color.parseColor(UiTheme.C_RED));
        } else if (state.gitUserName == null || state.gitUserEmail == null) {
            gitIdentityHint.setText("还没有设置提交身份，git 无法提交。");
            gitIdentityHint.setTextColor(Color.parseColor(UiTheme.C_YELLOW));
        } else {
            gitIdentityHint.setText("新提交使用 " + state.gitUserName + " <" + state.gitUserEmail + ">");
            gitIdentityHint.setTextColor(Color.parseColor(UiTheme.C_DIM));
        }

        GitHubManager.Account account = state.account;
        if (account != null && account.email == null) {
            gitNoreply.setVisibility(View.VISIBLE);
            gitNoreply.setText("GitHub 邮箱是私密的，将使用 " + account.noreplyEmail());
        } else {
            gitNoreply.setVisibility(View.GONE);
        }
        String desiredName = state.gitUserName != null ? state.gitUserName
                : account == null ? "" : account.name != null ? account.name : account.login;
        String desiredEmail = state.gitUserEmail != null ? state.gitUserEmail
                : account == null ? "" : account.email != null ? account.email : account.noreplyEmail();
        if (!gitName.isFocused()
                && (gitName.getText().toString().isEmpty()
                || gitName.getText().toString().equals(renderedGitName))) {
            gitName.setText(desiredName);
        }
        if (!gitEmail.isFocused()
                && (gitEmail.getText().toString().isEmpty()
                || gitEmail.getText().toString().equals(renderedGitEmail))) {
            gitEmail.setText(desiredEmail);
        }
        renderedGitName = desiredName;
        renderedGitEmail = desiredEmail;

        boolean changed = !gitName.getText().toString().trim().equals(nullToEmpty(state.gitUserName))
                || !gitEmail.getText().toString().trim().equals(nullToEmpty(state.gitUserEmail));
        btnSaveIdentity.setEnabled(changed
                && !gitName.getText().toString().trim().isEmpty()
                && gitEmail.getText().toString().contains("@")
                && state.busy == null);
    }

    private void renderRepos(GitHubManager.State state) {
        reposTitle.setText(state.reposLoaded ? "仓库（" + state.repos.size() + "）" : "仓库");
        btnReposRefresh.setEnabled(!state.reposLoading);
        btnReposRefresh.setVisibility(state.reposLoading ? View.GONE : View.VISIBLE);
        reposProgress.setVisibility(state.reposLoading ? View.VISIBLE : View.GONE);
        reposError.setVisibility(state.reposError == null ? View.GONE : View.VISIBLE);
        if (state.reposError != null) reposError.setText(state.reposError);
        repoSearch.setVisibility(state.repos.isEmpty() ? View.GONE : View.VISIBLE);
        btnShowMore.setVisibility(View.GONE);

        if (state.repos.isEmpty()) {
            reposEmpty.setVisibility(View.VISIBLE);
            reposEmpty.setText(state.reposLoading ? "正在加载仓库…"
                    : state.reposLoaded ? "这个账号还没有仓库。" : "点右上角刷新加载仓库。");
        } else {
            reposEmpty.setVisibility(View.GONE);
        }

        String query = repoSearch.getText().toString().trim().toLowerCase();
        List<GitHubManager.Repo> filtered = new ArrayList<>();
        for (GitHubManager.Repo repo : state.repos) {
            if (query.isEmpty()
                    || repo.fullName.toLowerCase().contains(query)
                    || (repo.description != null && repo.description.toLowerCase().contains(query))
                    || (repo.language != null && repo.language.toLowerCase().contains(query))) {
                filtered.add(repo);
            }
        }
        repoList.removeAllViews();
        int count = Math.min(filtered.size(), shownRepos);
        for (int i = 0; i < count; i++) {
            if (i > 0) addRepoDivider();
            repoList.addView(repoRow(filtered.get(i), state.account == null ? null : state.account.login));
        }
        if (filtered.size() > count) {
            btnShowMore.setVisibility(View.VISIBLE);
            btnShowMore.setText("显示更多（还有 " + (filtered.size() - count) + " 个）");
        } else if (!query.isEmpty() && filtered.isEmpty()) {
            reposEmpty.setVisibility(View.VISIBLE);
            reposEmpty.setText("没有匹配“" + query + "”的仓库。");
        }
    }

    private View repoRow(final GitHubManager.Repo repo, String ownLogin) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, UiTheme.dp(this, 8), 0, UiTheme.dp(this, 8));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> showRepoMenu(repo, v));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView repoIcon = new ImageView(this);
        repoIcon.setImageResource(repo.isPrivate ? R.drawable.ic_lock : R.drawable.ic_book);
        repoIcon.setColorFilter(Color.parseColor(UiTheme.C_DIM));
        titleRow.addView(repoIcon, new LinearLayout.LayoutParams(
                UiTheme.dp(this, 18), UiTheme.dp(this, 18)));
        TextView name = new TextView(this);
        boolean own = ownLogin != null && ownLogin.equalsIgnoreCase(repo.owner);
        name.setText(own ? repo.name : repo.fullName);
        name.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        name.setTextSize(13.5f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setSingleLine(true);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        nameParams.leftMargin = UiTheme.dp(this, 6);
        titleRow.addView(name, nameParams);
        if (repo.isPrivate) titleRow.addView(badge("私有", UiTheme.C_YELLOW));
        if (repo.isFork) titleRow.addView(badge("Fork", UiTheme.C_BLUE));
        if (repo.isArchived) titleRow.addView(badge("归档", UiTheme.C_DIM));
        row.addView(titleRow);

        if (repo.description != null && !repo.description.isEmpty()) {
            TextView desc = new TextView(this);
            desc.setText(repo.description);
            desc.setTextColor(Color.parseColor(UiTheme.C_DIM));
            desc.setTextSize(12f);
            desc.setMaxLines(2);
            desc.setPadding(0, UiTheme.dp(this, 3), 0, 0);
            row.addView(desc);
        }
        List<String> meta = new ArrayList<>();
        if (repo.language != null) meta.add(repo.language);
        if (repo.stars > 0) meta.add("★ " + repo.stars);
        if (repo.pushedAt != null && repo.pushedAt.length() >= 10) {
            meta.add("更新 " + repo.pushedAt.substring(0, 10));
        }
        if (!meta.isEmpty()) {
            TextView info = new TextView(this);
            info.setText(join(meta, "  ·  "));
            info.setTextColor(Color.parseColor(UiTheme.C_DIM));
            info.setTextSize(11f);
            info.setPadding(0, UiTheme.dp(this, 3), 0, 0);
            row.addView(info);
        }
        return row;
    }

    private void showRepoMenu(final GitHubManager.Repo repo, View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, "克隆并打开").setIcon(R.drawable.ic_cloud_download);
        menu.getMenu().add(0, 2, 1, "在 GitHub 打开").setIcon(R.drawable.ic_open_browser);
        menu.getMenu().add(0, 3, 2, "复制克隆地址").setIcon(R.drawable.ic_copy);
        try {
            java.lang.reflect.Field field = menu.getClass().getDeclaredField("mPopup");
            field.setAccessible(true);
            Object helper = field.get(menu);
            java.lang.reflect.Method method = helper.getClass().getMethod("setForceShowIcon", boolean.class);
            method.invoke(helper, true);
        } catch (Throwable ignored) {
        }
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    showCloneDialog(repo.cloneUrl, repo.name);
                    return true;
                case 2:
                    openUrl(repo.htmlUrl);
                    return true;
                case 3:
                    copy("克隆地址", repo.cloneUrl);
                    return true;
                default:
                    return false;
            }
        });
        menu.show();
    }

    private void showCloneDialog(String initialUrl, String initialName) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiTheme.dp(this, 20), UiTheme.dp(this, 8),
                UiTheme.dp(this, 20), UiTheme.dp(this, 4));

        EditText url = new EditText(this);
        url.setHint("仓库地址");
        url.setText(initialUrl);
        styleEdit(url);
        root.addView(url, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiTheme.dp(this, 44)));

        EditText folder = new EditText(this);
        folder.setHint("项目名（可选）");
        folder.setText(initialName);
        styleEdit(folder);
        LinearLayout.LayoutParams folderParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiTheme.dp(this, 44));
        folderParams.topMargin = UiTheme.dp(this, 8);
        root.addView(folder, folderParams);

        if (github.getState().signedIn) {
            TextView pick = new TextView(this);
            pick.setText("从我的仓库选择");
            pick.setPadding(0, UiTheme.dp(this, 4), 0, UiTheme.dp(this, 4));
            styleLink(pick);
            pick.setOnClickListener(v -> showRepoPicker(url, folder));
            root.addView(pick);
        }

        TextView status = new TextView(this);
        status.setText("克隆到 /root/" + (initialName == null ? "" : initialName));
        status.setTextColor(Color.parseColor(UiTheme.C_DIM));
        status.setTextSize(12f);
        status.setPadding(0, UiTheme.dp(this, 8), 0, 0);
        root.addView(status);

        ScrollView scroll = new ScrollView(this);
        TextView log = new TextView(this);
        log.setBackgroundResource(R.drawable.bg_mono);
        log.setPadding(UiTheme.dp(this, 10), UiTheme.dp(this, 10),
                UiTheme.dp(this, 10), UiTheme.dp(this, 10));
        log.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        log.setTextSize(10.5f);
        log.setTypeface(Typeface.MONOSPACE);
        scroll.addView(log);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiTheme.dp(this, 180));
        scrollParams.topMargin = UiTheme.dp(this, 8);
        root.addView(scroll, scrollParams);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams buttonsParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        buttonsParams.topMargin = UiTheme.dp(this, 10);
        root.addView(buttons, buttonsParams);

        TextView start = new TextView(this);
        start.setText("开始克隆");
        start.setGravity(Gravity.CENTER);
        start.setTextColor(Color.WHITE);
        start.setTextSize(12.5f);
        start.setTypeface(Typeface.DEFAULT_BOLD);
        start.setBackgroundResource(R.drawable.bg_button_primary);
        start.setPadding(0, UiTheme.dp(this, 9), 0, UiTheme.dp(this, 9));
        start.setClickable(true);
        buttons.addView(start, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView openTerminal = new TextView(this);
        openTerminal.setText("打开终端");
        openTerminal.setGravity(Gravity.CENTER);
        openTerminal.setTextColor(Color.WHITE);
        openTerminal.setTextSize(12.5f);
        openTerminal.setTypeface(Typeface.DEFAULT_BOLD);
        openTerminal.setBackgroundResource(R.drawable.bg_button_primary);
        openTerminal.setPadding(0, UiTheme.dp(this, 9), 0, UiTheme.dp(this, 9));
        openTerminal.setClickable(true);
        openTerminal.setVisibility(View.GONE);
        LinearLayout.LayoutParams openParams = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        openParams.leftMargin = UiTheme.dp(this, 8);
        buttons.addView(openTerminal, openParams);

        TextView close = new TextView(this);
        close.setText("关闭");
        close.setGravity(Gravity.CENTER);
        close.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        close.setTextSize(12.5f);
        close.setBackgroundResource(R.drawable.bg_button);
        close.setPadding(UiTheme.dp(this, 14), UiTheme.dp(this, 9),
                UiTheme.dp(this, 14), UiTheme.dp(this, 9));
        close.setClickable(true);
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        closeParams.leftMargin = UiTheme.dp(this, 8);
        buttons.addView(close, closeParams);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("克隆仓库")
                .setView(root)
                .create();
        final boolean[] running = {false};
        final String[] clonedPath = {null};
        final String[] clonedName = {initialName};

        start.setOnClickListener(v -> {
            String repoUrl = url.getText().toString().trim();
            String name = folder.getText().toString().trim();
            if (repoUrl.isEmpty()) {
                toast("输入仓库地址");
                return;
            }
            running[0] = true;
            clonedName[0] = name.isEmpty() ? GitHubManager.repoNameOf(repoUrl) : name;
            start.setEnabled(false);
            start.setText("克隆中…");
            url.setEnabled(false);
            folder.setEnabled(false);
            log.setText("");
            status.setText("正在克隆…");
            close.setText("取消克隆");
            showClone(repoUrl, name, status, log, scroll, start, openTerminal, close, running,
                    clonedPath, clonedName, dialog);
        });
        close.setOnClickListener(v -> {
            if (running[0]) {
                github.cancelClone();
                return;
            }
            dialog.dismiss();
        });
        openTerminal.setOnClickListener(v -> {
            String path = clonedPath[0];
            if (path != null) {
                openTerminal(path, clonedName[0]);
                dialog.dismiss();
            }
        });
        dialog.setOnDismissListener(d -> {
            if (running[0]) github.cancelClone();
        });
        dialog.show();
    }

    private void showRepoPicker(final EditText url, final EditText folder) {
        List<GitHubManager.Repo> source = github.getState().repos;
        if (source.isEmpty()) {
            github.loadRepos();
            toast("正在加载仓库，稍后再点一次");
            return;
        }
        final List<GitHubManager.Repo> all = new ArrayList<>(source);
        final List<GitHubManager.Repo> filtered = new ArrayList<>(all);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiTheme.dp(this, 20), UiTheme.dp(this, 8),
                UiTheme.dp(this, 20), UiTheme.dp(this, 8));

        EditText search = new EditText(this);
        search.setHint("搜索仓库");
        styleEdit(search);
        root.addView(search, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiTheme.dp(this, 44)));

        android.widget.ListView list = new android.widget.ListView(this);
        final android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(
                this, android.R.layout.simple_list_item_1);
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiTheme.dp(this, 300)));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("选择仓库")
                .setView(root)
                .setNegativeButton("取消", null)
                .create();

        final Runnable apply = () -> {
            adapter.clear();
            for (GitHubManager.Repo repo : filtered) {
                adapter.add(repo.fullName + (repo.isPrivate ? "（私有）" : ""));
            }
            adapter.notifyDataSetChanged();
        };
        apply.run();

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                String query = s.toString().trim().toLowerCase();
                filtered.clear();
                for (GitHubManager.Repo repo : all) {
                    if (query.isEmpty()
                            || repo.fullName.toLowerCase().contains(query)
                            || (repo.description != null && repo.description.toLowerCase().contains(query))) {
                        filtered.add(repo);
                    }
                }
                apply.run();
            }
        });
        list.setOnItemClickListener((parent, view, position, id) -> {
            GitHubManager.Repo repo = filtered.get(position);
            url.setText(repo.cloneUrl);
            folder.setText(repo.name);
            dialog.dismiss();
        });
        dialog.show();
    }

    private void showClone(String repoUrl, String folder, TextView status, TextView log,
                           ScrollView scroll, TextView start, TextView openTerminal, TextView close,
                           boolean[] running, String[] clonedPath, String[] clonedName,
                           AlertDialog dialog) {
        github.cloneRepo(repoUrl, folder, new GitHubManager.CloneListener() {
            @Override
            public void onLine(String line) {
                runOnUiThread(() -> {
                    if (line == null || line.trim().isEmpty()) return;
                    log.append(line + "\n");
                    if (log.length() > 12000) log.setText(log.getText().subSequence(
                            log.length() - 12000, log.length()));
                    scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
                });
            }

            @Override
            public void onFinished(boolean success, String path, String message) {
                runOnUiThread(() -> {
                    running[0] = false;
                    status.setText(message);
                    status.setTextColor(Color.parseColor(success ? UiTheme.C_GREEN : UiTheme.C_RED));
                    start.setVisibility(View.GONE);
                    close.setText("关闭");
                    if (success) {
                        clonedPath[0] = path;
                        status.setText(message + "，正在打开终端…");
                        status.postDelayed(() -> {
                            openTerminal(path, clonedName[0]);
                            dialog.dismiss();
                        }, 900);
                    }
                });
            }
        });
    }

    private void openTerminal(String path, String name) {
        Intent service = new Intent(this, TerminalService.class)
                .setAction(TerminalService.ACTION_NEW_SESSION)
                .putExtra(TerminalService.EXTRA_SESSION_LABEL, name)
                .putExtra(TerminalService.EXTRA_SESSION_WORKDIR, path);
        startService(service);
        startActivity(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this)
                .setTitle("退出 GitHub")
                .setMessage("退出后 gh 会忘记这个登录，git 也不能再推送。")
                .setPositiveButton("退出登录", (dialog, which) -> github.logout())
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- small helpers ----------------

    private void addDetail(String label, String value, boolean mono, boolean error) {
        if (value == null || value.trim().isEmpty()) return;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, UiTheme.dp(this, 3), 0, UiTheme.dp(this, 3));
        TextView labelView = new TextView(this);
        labelView.setText(label);
        labelView.setTextColor(Color.parseColor(UiTheme.C_DIM));
        labelView.setTextSize(11.5f);
        labelView.setPadding(0, 0, UiTheme.dp(this, 8), 0);
        row.addView(labelView, new LinearLayout.LayoutParams(UiTheme.dp(this, 96),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView valueView = new TextView(this);
        valueView.setText(value);
        valueView.setTextColor(Color.parseColor(error ? UiTheme.C_RED : UiTheme.C_TEXT));
        valueView.setTextSize(12f);
        if (mono) valueView.setTypeface(Typeface.MONOSPACE);
        valueView.setTextIsSelectable(true);
        row.addView(valueView, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        accountRows.addView(row);
    }

    private void addText(String value) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        text.setTextSize(12.5f);
        text.setPadding(0, UiTheme.dp(this, 4), 0, UiTheme.dp(this, 4));
        accountRows.addView(text);
    }

    private void addDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(Color.parseColor(UiTheme.C_BORDER));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1);
        params.topMargin = UiTheme.dp(this, 7);
        params.bottomMargin = UiTheme.dp(this, 7);
        accountRows.addView(divider, params);
    }

    private void addRepoDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(Color.parseColor(UiTheme.C_BORDER));
        repoList.addView(divider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1));
    }

    private TextView badge(String text, String color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(Color.parseColor(color));
        view.setTextSize(9.5f);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        String bg;
        if (UiTheme.C_GREEN.equals(color)) bg = UiTheme.C_GREEN_BG;
        else if (UiTheme.C_RED.equals(color)) bg = UiTheme.C_RED_BG;
        else if (UiTheme.C_BLUE.equals(color)) bg = UiTheme.C_BLUE_BG;
        else if (UiTheme.C_YELLOW.equals(color)) bg = UiTheme.C_YELLOW_BG;
        else bg = UiTheme.C_SURFACE_ALT;
        view.setBackground(UiTheme.roundRect(this, bg, null, 0, 5));
        view.setPadding(UiTheme.dp(this, 6), UiTheme.dp(this, 2),
                UiTheme.dp(this, 6), UiTheme.dp(this, 2));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.leftMargin = UiTheme.dp(this, 4);
        view.setLayoutParams(params);
        return view;
    }

    private void setBadge(TextView view, String text, String color) {
        view.setText(text);
        view.setTextColor(Color.parseColor(color));
        view.setBackground(UiTheme.roundRect(this, UiTheme.C_BLUE_BG, null, 0, 5));
    }

    private boolean showAvatar(String url) {
        if (url == null || url.isEmpty()) {
            ghAvatar.setVisibility(View.GONE);
            return false;
        }
        if (url.equals(loadedAvatarUrl) && ghAvatar.getDrawable() != null) {
            ghAvatar.setVisibility(View.VISIBLE);
            ghIcon.setVisibility(View.GONE);
            return true;
        }
        ghAvatar.setVisibility(View.GONE);
        if (!url.equals(loadingAvatarUrl)) {
            loadingAvatarUrl = url;
            imageLoader.execute(() -> {
                Bitmap bitmap = null;
                HttpURLConnection connection = null;
                try {
                    connection = (HttpURLConnection) new URL(url).openConnection();
                    connection.setConnectTimeout(10000);
                    connection.setReadTimeout(10000);
                    connection.setInstanceFollowRedirects(true);
                    connection.setRequestProperty("User-Agent", "Appine");
                    connection.setRequestProperty("Accept", "image/*");
                    bitmap = BitmapFactory.decodeStream(connection.getInputStream());
                } catch (Throwable ignored) {
                } finally {
                    if (connection != null) connection.disconnect();
                }
                final Bitmap result = bitmap;
                runOnUiThread(() -> {
                    loadingAvatarUrl = null;
                    GitHubManager.Account account = github.getState().account;
                    if (result != null && account != null && url.equals(account.avatarUrl)) {
                        loadedAvatarUrl = url;
                        ghAvatar.setImageBitmap(result);
                        ghAvatar.setVisibility(View.VISIBLE);
                        ghIcon.setVisibility(View.GONE);
                    }
                });
            });
        }
        return false;
    }

    private void icon(TextView view, int iconRes, String color) {
        view.setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0);
        view.setCompoundDrawablePadding(UiTheme.dp(this, 6));
        Drawable[] drawables = view.getCompoundDrawables();
        if (drawables[0] != null) {
            drawables[0].setTint(Color.parseColor(color));
            int size = UiTheme.dp(this, 17);
            drawables[0].setBounds(0, 0, size, size);
        }
    }

    private void setStatusIcon(int iconRes, String color, int background) {
        ghAvatar.setVisibility(View.GONE);
        ghIcon.setVisibility(View.VISIBLE);
        ghIcon.setImageResource(iconRes);
        ghIcon.setColorFilter(Color.parseColor(color));
        String bg;
        if (UiTheme.C_GREEN.equals(color)) bg = UiTheme.C_GREEN_BG;
        else if (UiTheme.C_RED.equals(color)) bg = UiTheme.C_RED_BG;
        else if (UiTheme.C_BLUE.equals(color)) bg = UiTheme.C_BLUE_BG;
        else bg = UiTheme.C_YELLOW_BG;
        ghIconBox.setBackground(UiTheme.roundRect(this, bg, null, 0, 12));
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String join(List<String> values, String separator) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (builder.length() > 0) builder.append(separator);
            builder.append(value);
        }
        return builder.toString();
    }

    private static String joinLast(List<String> lines, int count) {
        if (lines == null || lines.isEmpty()) return "";
        int start = Math.max(0, lines.size() - count);
        StringBuilder builder = new StringBuilder();
        for (int i = start; i < lines.size(); i++) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(lines.get(i));
        }
        return builder.toString();
    }

    private void stylePrimary(TextView view) {
        view.setTextColor(Color.WHITE);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setGravity(Gravity.CENTER);
        view.setClickable(true);
        view.setFocusable(true);
    }

    private void styleSecondary(TextView view) {
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        view.setGravity(Gravity.CENTER);
        view.setClickable(true);
        view.setFocusable(true);
    }

    private void styleLink(TextView view) {
        view.setTextColor(Color.parseColor(UiTheme.C_BLUE));
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setClickable(true);
        view.setFocusable(true);
    }

    private void styleEdit(EditText view) {
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        view.setHintTextColor(Color.parseColor(UiTheme.C_DIM));
        view.setTextSize(13f);
    }

    private void styleMono(TextView view) {
        view.setTypeface(Typeface.MONOSPACE);
    }

    private void copy(String label, String text) {
        if (text == null) return;
        ClipboardManager manager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager != null) {
            manager.setPrimaryClip(ClipData.newPlainText(label, text));
            toast("已复制");
        }
    }

    private void openUrl(String url) {
        if (url == null || url.isEmpty()) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) {
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
