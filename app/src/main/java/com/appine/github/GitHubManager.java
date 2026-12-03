package com.appine.github;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.appine.ubuntu.UbuntuShell;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GitHub through the GitHub CLI in the Ubuntu rootfs, like AntiGem's GitHub screen: install gh,
 * sign in with the browser (device code) or a token, make git use that login, show the account,
 * list repositories and clone one.
 */
public final class GitHubManager {
    private static final String TAG = "AppineGitHub";
    private static final String HOST = "github.com";
    public static final String TOKEN_URL =
            "https://github.com/settings/tokens/new?scopes=repo,read:org,gist,workflow&description=Appine";

    public interface Listener {
        void onStateChanged(State state);
    }

    public interface CloneListener {
        void onLine(String line);

        void onFinished(boolean success, String path, String message);
    }

    public static final class Account {
        public final String login;
        public final long id;
        public final String name;
        public final String email;
        public final String avatarUrl;
        public final String htmlUrl;
        public final String bio;
        public final String company;
        public final String location;
        public final String blog;
        public final int publicRepos;
        public final Integer privateRepos;
        public final int followers;
        public final int following;
        public final String plan;
        public final String createdAt;

        Account(String login, long id, String name, String email, String avatarUrl, String htmlUrl,
                String bio, String company, String location, String blog, int publicRepos,
                Integer privateRepos, int followers, int following, String plan, String createdAt) {
            this.login = login;
            this.id = id;
            this.name = name;
            this.email = email;
            this.avatarUrl = avatarUrl;
            this.htmlUrl = htmlUrl;
            this.bio = bio;
            this.company = company;
            this.location = location;
            this.blog = blog;
            this.publicRepos = publicRepos;
            this.privateRepos = privateRepos;
            this.followers = followers;
            this.following = following;
            this.plan = plan;
            this.createdAt = createdAt;
        }

        public String noreplyEmail() {
            return id + "+" + login + "@users.noreply.github.com";
        }
    }

    public static final class Repo {
        public final String fullName;
        public final String name;
        public final String owner;
        public final String description;
        public final boolean isPrivate;
        public final boolean isFork;
        public final boolean isArchived;
        public final String htmlUrl;
        public final String cloneUrl;
        public final String pushedAt;
        public final int stars;
        public final String language;

        Repo(String fullName, String name, String owner, String description, boolean isPrivate,
             boolean isFork, boolean isArchived, String htmlUrl, String cloneUrl, String pushedAt,
             int stars, String language) {
            this.fullName = fullName;
            this.name = name;
            this.owner = owner;
            this.description = description;
            this.isPrivate = isPrivate;
            this.isFork = isFork;
            this.isArchived = isArchived;
            this.htmlUrl = htmlUrl;
            this.cloneUrl = cloneUrl;
            this.pushedAt = pushedAt;
            this.stars = stars;
            this.language = language;
        }
    }

    public static final class Login {
        public enum Kind { IDLE, STARTING, WAITING_FOR_BROWSER, FINISHING, FAILED }

        public final Kind kind;
        public final String code;
        public final String url;
        public final String message;

        private Login(Kind kind, String code, String url, String message) {
            this.kind = kind;
            this.code = code;
            this.url = url;
            this.message = message;
        }

        public static Login idle() { return new Login(Kind.IDLE, null, null, null); }
        public static Login starting() { return new Login(Kind.STARTING, null, null, null); }
        public static Login waiting(String code, String url) { return new Login(Kind.WAITING_FOR_BROWSER, code, url, null); }
        public static Login finishing() { return new Login(Kind.FINISHING, null, null, null); }
        public static Login failed(String message) { return new Login(Kind.FAILED, null, null, message); }
    }

    public static final class State {
        public Boolean ghInstalled;
        public String ghVersion;
        public boolean gitInstalled = true;
        public boolean refreshing;
        public boolean installing;
        public List<String> installLog = new ArrayList<>();
        public String installError;
        public boolean signedIn;
        public String authProblem;
        public Account account;
        public String accountError;
        public String scopes;
        public String tokenSource;
        public String gitProtocol;
        public boolean gitCredentialHelper;
        public String gitUserName;
        public String gitUserEmail;
        public Login login = Login.idle();
        public List<Repo> repos = new ArrayList<>();
        public boolean reposLoading;
        public boolean reposLoaded;
        public String reposError;
        public String busy;
        public String message;
        public boolean isError;

        State() {
        }

        State(State other) {
            ghInstalled = other.ghInstalled;
            ghVersion = other.ghVersion;
            gitInstalled = other.gitInstalled;
            refreshing = other.refreshing;
            installing = other.installing;
            installLog = new ArrayList<>(other.installLog);
            installError = other.installError;
            signedIn = other.signedIn;
            authProblem = other.authProblem;
            account = other.account;
            accountError = other.accountError;
            scopes = other.scopes;
            tokenSource = other.tokenSource;
            gitProtocol = other.gitProtocol;
            gitCredentialHelper = other.gitCredentialHelper;
            gitUserName = other.gitUserName;
            gitUserEmail = other.gitUserEmail;
            login = other.login;
            repos = new ArrayList<>(other.repos);
            reposLoading = other.reposLoading;
            reposLoaded = other.reposLoaded;
            reposError = other.reposError;
            busy = other.busy;
            message = other.message;
            isError = other.isError;
        }
    }

    private static volatile GitHubManager instance;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Object stateLock = new Object();
    private State state = new State();

    private volatile UbuntuShell.Task loginTask;
    private volatile UbuntuShell.Task cloneTask;

    private GitHubManager(Context context) {
        this.context = context.getApplicationContext();
    }

    public static synchronized void init(Context context) {
        if (instance == null) instance = new GitHubManager(context);
    }

    public static GitHubManager get(Context context) {
        init(context);
        return instance;
    }

    public void addListener(Listener listener) {
        listeners.addIfAbsent(listener);
        listener.onStateChanged(getState());
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public State getState() {
        synchronized (stateLock) {
            return new State(state);
        }
    }

    private void publish() {
        final State snapshot;
        synchronized (stateLock) {
            snapshot = new State(state);
        }
        main.post(() -> {
            for (Listener listener : listeners) listener.onStateChanged(snapshot);
        });
    }

    private void report(String message, boolean isError) {
        synchronized (stateLock) {
            state.message = message;
            state.isError = isError;
        }
        publish();
    }

    public void clearMessage() {
        synchronized (stateLock) {
            state.message = null;
            state.isError = false;
        }
        publish();
    }

    public void dismissLoginError() {
        synchronized (stateLock) {
            if (state.login.kind == Login.Kind.FAILED) state.login = Login.idle();
        }
        publish();
    }

    // ---------------- status ----------------

    public void refresh(final boolean quiet) {
        worker.execute(() -> refreshSync(quiet));
    }

    private void refreshSync(boolean quiet) {
        if (!quiet) {
            synchronized (stateLock) { state.refreshing = true; }
            publish();
        }
        try {
            refreshNow();
        } finally {
            synchronized (stateLock) { state.refreshing = false; }
            publish();
        }
    }

    private List<String> refreshNow() {
        if (!UbuntuShell.isAvailable(context)) {
            synchronized (stateLock) {
                state.ghInstalled = false;
                state.ghVersion = null;
                state.signedIn = false;
                state.account = null;
            }
            report("Ubuntu 还没有安装，请先在 Appine 里安装 Ubuntu", true);
            return new ArrayList<>();
        }
        String script = "if command -v git >/dev/null 2>&1; then echo \"@@GIT 1\"; else echo \"@@GIT 0\"; fi\n"
                + "echo \"@@GITNAME $(git config --global user.name 2>/dev/null)\"\n"
                + "echo \"@@GITEMAIL $(git config --global user.email 2>/dev/null)\"\n"
                + "echo \"@@HELPER $(git config --global --get-all credential.https://github.com.helper 2>/dev/null | tr '\\n' ' ')\"\n"
                + "command -v gh >/dev/null 2>&1 || { echo \"@@NOGH\"; exit 0; }\n"
                + "echo \"@@VER $(gh --version 2>/dev/null | head -1)\"\n"
                + "if gh auth token -h " + HOST + " >/dev/null 2>&1; then echo \"@@AUTH 1\"; else echo \"@@AUTH 0\"; fi\n"
                + "echo \"@@STATUS $(gh auth status -h " + HOST + " --json hosts 2>/dev/null | tr -d '\\n')\"\n";
        UbuntuShell.Result out = UbuntuShell.exec(context, script, 45, false, null);
        if (!out.output.contains("@@GIT")) {
            synchronized (stateLock) {
                state.ghInstalled = false;
                state.ghVersion = null;
                state.signedIn = false;
                state.account = null;
            }
            report(out.output.isEmpty() ? "无法在 Ubuntu 里运行命令" : out.output, true);
            return new ArrayList<>();
        }
        String git = value(out.output, "GIT");
        String noGh = value(out.output, "NOGH");
        String version = value(out.output, "VER");
        String auth = value(out.output, "AUTH");
        boolean ghInstalled = noGh == null && version != null;
        boolean signedIn = ghInstalled && "1".equals(auth);
        String scopes = null;
        String tokenSource = null;
        String gitProtocol = null;
        String authProblem = null;
        String status = value(out.output, "STATUS");
        if (status != null && !status.isEmpty()) {
            try {
                JSONObject hosts = new JSONObject(status).optJSONObject("hosts");
                JSONArray array = hosts == null ? null : hosts.optJSONArray(HOST);
                JSONObject entry = null;
                if (array != null && array.length() > 0) {
                    for (int i = 0; i < array.length(); i++) {
                        JSONObject candidate = array.optJSONObject(i);
                        if (candidate != null && candidate.optBoolean("active")) {
                            entry = candidate;
                            break;
                        }
                    }
                    if (entry == null) entry = array.optJSONObject(0);
                }
                if (entry != null) {
                    scopes = emptyToNull(entry.optString("scopes"));
                    tokenSource = emptyToNull(entry.optString("tokenSource"));
                    gitProtocol = emptyToNull(entry.optString("gitProtocol"));
                    String st = entry.optString("state");
                    if (!st.isEmpty() && !"success".equals(st)) {
                        authProblem = entry.optString("error");
                        if (authProblem == null || authProblem.isEmpty()) {
                            authProblem = "保存的 GitHub 登录已失效（" + st + "）";
                        }
                    }
                }
            } catch (Throwable failure) {
                Log.w(TAG, "Cannot parse gh auth status", failure);
            }
        }
        synchronized (stateLock) {
            state.gitInstalled = "1".equals(git);
            state.gitUserName = emptyToNull(value(out.output, "GITNAME"));
            state.gitUserEmail = emptyToNull(value(out.output, "GITEMAIL"));
            String helper = value(out.output, "HELPER");
            state.gitCredentialHelper = helper != null && helper.contains("auth git-credential");
            state.ghInstalled = ghInstalled;
            state.ghVersion = version;
            state.signedIn = signedIn;
            state.scopes = scopes;
            state.tokenSource = tokenSource;
            state.gitProtocol = gitProtocol;
            state.authProblem = authProblem;
            state.account = signedIn ? state.account : null;
            state.accountError = signedIn ? state.accountError : null;
            state.repos = signedIn ? state.repos : new ArrayList<>();
            state.reposLoaded = signedIn && state.reposLoaded;
        }
        publish();
        if (!signedIn) return new ArrayList<>();
        loadAccount();
        return ensureGitReady();
    }

    private List<String> ensureGitReady() {
        State s = getState();
        if (!s.signedIn || !s.gitInstalled) return new ArrayList<>();
        List<String> done = new ArrayList<>();
        if (!s.gitCredentialHelper) {
            UbuntuShell.Result result = UbuntuShell.exec(context,
                    "gh auth setup-git -h " + HOST, 30, false, null);
            if (result.exitCode == 0) {
                synchronized (stateLock) { state.gitCredentialHelper = true; }
                done.add("git 已使用 GitHub 登录");
            }
        }
        Account account = s.account;
        if (account != null && (s.gitUserName == null || s.gitUserEmail == null)) {
            String name = s.gitUserName != null ? s.gitUserName : account.name != null ? account.name : account.login;
            String email = s.gitUserEmail != null ? s.gitUserEmail : account.email != null ? account.email : account.noreplyEmail();
            if (setGitIdentityNow(name, email)) {
                synchronized (stateLock) {
                    state.gitUserName = name;
                    state.gitUserEmail = email;
                }
                done.add("提交身份已设为 " + name + " <" + email + ">");
            }
        }
        publish();
        return done;
    }

    private void loadAccount() {
        UbuntuShell.Result result = UbuntuShell.exec(context, "gh api user", 30, false, null);
        String text = result.output;
        int start = text.indexOf('{');
        if (result.exitCode != 0 || start < 0) {
            synchronized (stateLock) {
                state.accountError = lastLine(text);
                if (state.accountError == null) state.accountError = "无法读取账号（exit " + result.exitCode + "）";
            }
            publish();
            return;
        }
        try {
            Account account = parseAccount(new JSONObject(text.substring(start)));
            synchronized (stateLock) {
                state.account = account;
                state.accountError = null;
            }
        } catch (Throwable failure) {
            synchronized (stateLock) {
                state.accountError = "无法解析 GitHub 账号信息";
            }
        }
        publish();
    }

    private static Account parseAccount(JSONObject o) {
        return new Account(
                o.optString("login"),
                o.optLong("id"),
                emptyToNull(o.optString("name")),
                emptyToNull(o.optString("email")),
                emptyToNull(o.optString("avatar_url")),
                emptyToNull(o.optString("html_url")),
                emptyToNull(o.optString("bio")),
                emptyToNull(o.optString("company")),
                emptyToNull(o.optString("location")),
                emptyToNull(o.optString("blog")),
                o.optInt("public_repos"),
                o.has("total_private_repos") && !o.isNull("total_private_repos") ? o.optInt("total_private_repos") : null,
                o.optInt("followers"),
                o.optInt("following"),
                o.optJSONObject("plan") == null ? null : emptyToNull(o.optJSONObject("plan").optString("name")),
                emptyToNull(o.optString("created_at")));
    }

    // ---------------- install ----------------

    public void installGh() {
        if (getState().installing) return;
        worker.execute(() -> {
            synchronized (stateLock) {
                state.installing = true;
                state.installLog = new ArrayList<>();
                state.installError = null;
            }
            publish();
            appendInstallLog("$ apt-get install git gh");
            String base = "export DEBIAN_FRONTEND=noninteractive; dpkg --configure -a >/dev/null 2>&1; "
                    + "apt-get update -q && apt-get install -y -q --no-install-recommends "
                    + "-o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold git gh";
            UbuntuShell.Result result = UbuntuShell.exec(context, base, 1800, true,
                    line -> { if (!line.trim().isEmpty()) appendInstallLog(line); });
            refreshNow();
            if (!Boolean.TRUE.equals(getState().ghInstalled)) {
                // Ubuntu's gh can be missing or too old: use GitHub's own apt repository.
                appendInstallLog("Ubuntu 源里没有可用的 gh，改用 GitHub 官方源");
                String fallback = "export DEBIAN_FRONTEND=noninteractive; "
                        + "apt-get install -y -q wget ca-certificates && "
                        + "mkdir -p -m 755 /etc/apt/keyrings && "
                        + "wget -qO /etc/apt/keyrings/githubcli-archive-keyring.gpg https://cli.github.com/packages/githubcli-archive-keyring.gpg && "
                        + "chmod go+r /etc/apt/keyrings/githubcli-archive-keyring.gpg && "
                        + "echo \"deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/githubcli-archive-keyring.gpg] https://cli.github.com/packages stable main\" "
                        + "> /etc/apt/sources.list.d/github-cli.list && "
                        + "apt-get update -q && apt-get install -y -q gh";
                result = UbuntuShell.exec(context, fallback, 1800, true,
                        line -> { if (!line.trim().isEmpty()) appendInstallLog(line); });
                refreshNow();
            }
            boolean ok = Boolean.TRUE.equals(getState().ghInstalled);
            synchronized (stateLock) {
                state.installing = false;
                state.installError = ok ? null : "安装失败（exit " + result.exitCode + "），检查上面的输出和网络";
            }
            publish();
            if (ok) appendInstallLog("✓ " + (getState().ghVersion == null ? "gh 已安装" : getState().ghVersion));
        });
    }

    private void appendInstallLog(String line) {
        synchronized (stateLock) {
            List<String> log = new ArrayList<>(state.installLog);
            log.add(line);
            while (log.size() > 400) log.remove(0);
            state.installLog = log;
        }
        publish();
    }

    // ---------------- sign in ----------------

    public void startBrowserLogin() {
        if (getState().login.kind == Login.Kind.STARTING
                || getState().login.kind == Login.Kind.WAITING_FOR_BROWSER
                || getState().login.kind == Login.Kind.FINISHING) return;
        synchronized (stateLock) {
            state.login = Login.starting();
            state.message = null;
        }
        publish();
        worker.execute(() -> {
            StringBuilder lines = new StringBuilder();
            String command = "export BROWSER=true GH_NO_UPDATE_NOTIFIER=1 GH_SPINNER_DISABLED=1 NO_COLOR=1; "
                    + "sh -c 'echo $$ > /tmp/appine-gh-login.pid; exec timeout 960 gh auth login -h " + HOST
                    + " -p https --web -s workflow'";
            UbuntuShell.Task task = null;
            try {
                task = UbuntuShell.start(context, command, false);
                loginTask = task;
                task.closeInput();
                final UbuntuShell.Task running = task;
                final Pattern codePattern = Pattern.compile(
                        "one-time code\\W+([A-Z0-9]{4}-[A-Z0-9]{4})", Pattern.CASE_INSENSITIVE);
                final Pattern urlPattern = Pattern.compile("https://\\S*/login/device\\S*");
                java.io.BufferedReader reader = new java.io.BufferedReader(
                        new java.io.InputStreamReader(running.output()));
                String line;
                while ((line = reader.readLine()) != null) {
                    lines.append(line).append('\n');
                    Matcher code = codePattern.matcher(line);
                    Matcher url = urlPattern.matcher(line);
                    String foundUrl = url.find() ? url.group() : "https://github.com/login/device";
                    if (code.find()) {
                        String value = code.group(1);
                        Login current = getState().login;
                        if (current.kind != Login.Kind.WAITING_FOR_BROWSER) {
                            synchronized (stateLock) { state.login = Login.waiting(value, foundUrl); }
                            publish();
                        }
                    }
                    if (line.contains("Authentication complete") || line.contains("Logged in as")) {
                        synchronized (stateLock) { state.login = Login.finishing(); }
                        publish();
                    }
                }
                int exit = running.waitFor();
                if (task.isCancelled() || getState().login.kind == Login.Kind.IDLE) return;
                UbuntuShell.exec(context, "rm -f /tmp/appine-gh-login.pid", 10, false, null);
                if (exit != 0) {
                    String reason = lastUsefulLine(lines.toString());
                    if (exit == 124) reason = "验证码过期了，请重新登录";
                    if (reason == null) reason = "gh 退出码 " + exit;
                    synchronized (stateLock) { state.login = Login.failed(reason); }
                    publish();
                    return;
                }
                finishLogin();
            } catch (Throwable failure) {
                if (task != null && task.isCancelled()) return;
                synchronized (stateLock) {
                    state.login = Login.failed(failure.getMessage() == null ? failure.toString() : failure.getMessage());
                }
                publish();
            } finally {
                loginTask = null;
            }
        });
    }

    public void cancelLogin() {
        synchronized (stateLock) {
            state.login = Login.idle();
        }
        publish();
        UbuntuShell.Task task = loginTask;
        loginTask = null;
        if (task != null) task.cancel();
        worker.execute(() -> UbuntuShell.exec(context,
                "kill $(cat /tmp/appine-gh-login.pid 2>/dev/null) 2>/dev/null; rm -f /tmp/appine-gh-login.pid",
                10, false, null));
    }

    public void loginWithToken(String token) {
        String value = token == null ? "" : token.trim();
        if (value.isEmpty()) return;
        Login current = getState().login;
        if (current.kind == Login.Kind.STARTING || current.kind == Login.Kind.FINISHING) return;
        synchronized (stateLock) { state.login = Login.finishing(); state.message = null; }
        publish();
        worker.execute(() -> {
            UbuntuShell.Task task = null;
            StringBuilder output = new StringBuilder();
            try {
                String command = "export GH_NO_UPDATE_NOTIFIER=1 GH_SPINNER_DISABLED=1 NO_COLOR=1; "
                        + "gh auth login -h " + HOST + " -p https --with-token";
                task = UbuntuShell.start(context, command, false);
                loginTask = task;
                task.writeInput(value + "\n");
                task.closeInput();
                java.io.BufferedReader reader = new java.io.BufferedReader(
                        new java.io.InputStreamReader(task.output()));
                String line;
                while ((line = reader.readLine()) != null) output.append(line).append('\n');
                int exit = task.waitFor();
                if (task.isCancelled()) return;
                if (exit != 0) {
                    String reason = firstErrorLine(output.toString());
                    synchronized (stateLock) {
                        state.login = Login.failed(reason == null ? "gh 退出码 " + exit : reason);
                    }
                    publish();
                    return;
                }
                finishLogin();
            } catch (Throwable failure) {
                synchronized (stateLock) {
                    state.login = Login.failed(failure.getMessage() == null ? failure.toString() : failure.getMessage());
                }
                publish();
            } finally {
                loginTask = null;
            }
        });
    }

    private void finishLogin() {
        synchronized (stateLock) { state.login = Login.finishing(); }
        publish();
        UbuntuShell.Result setup = UbuntuShell.exec(context, "gh auth setup-git -h " + HOST, 30, false, null);
        List<String> notes = refreshNow();
        Account account = getState().account;
        synchronized (stateLock) { state.login = Login.idle(); }
        publish();
        if (setup.exitCode != 0) {
            report("已登录，但 git 配置失败：" + shorten(setup.output, 300), true);
        } else {
            StringBuilder text = new StringBuilder("已登录为 @")
                    .append(account == null ? "GitHub 用户" : account.login)
                    .append("，git 已使用该账号");
            for (String note : notes) {
                if (!note.startsWith("git 已使用")) text.append("；").append(note);
            }
            report(text.toString(), false);
        }
        loadRepos();
    }

    public void logout() {
        Account account = getState().account;
        worker.execute(() -> {
            synchronized (stateLock) { state.busy = "正在退出 GitHub"; }
            publish();
            String command = "gh auth logout -h " + HOST
                    + (account == null ? "" : " -u " + q(account.login));
            UbuntuShell.Result result = UbuntuShell.exec(context, command, 30, false, null);
            synchronized (stateLock) {
                state.busy = null;
                state.account = null;
                state.repos = new ArrayList<>();
                state.reposLoaded = false;
            }
            refreshNow();
            if (getState().signedIn) {
                report(shorten(result.output, 300).isEmpty() ? "退出登录失败" : shorten(result.output, 300), true);
            } else {
                report("已退出 GitHub", false);
            }
        });
    }

    // ---------------- git ----------------

    public void setupGit() {
        worker.execute(() -> {
            synchronized (stateLock) { state.busy = "正在配置 git"; }
            publish();
            UbuntuShell.Result result = UbuntuShell.exec(context, "gh auth setup-git -h " + HOST, 30, false, null);
            synchronized (stateLock) { state.busy = null; }
            refreshNow();
            report(result.exitCode == 0 ? "git 现在使用你的 GitHub 登录" :
                    (shorten(result.output, 300).isEmpty() ? "gh auth setup-git 失败" : shorten(result.output, 300)),
                    result.exitCode != 0);
        });
    }

    public void setGitIdentity(String name, String email) {
        final String finalName = name == null ? "" : name.trim();
        final String finalEmail = email == null ? "" : email.trim();
        worker.execute(() -> {
            synchronized (stateLock) { state.busy = "正在保存 git 身份"; }
            publish();
            boolean ok = setGitIdentityNow(finalName, finalEmail);
            synchronized (stateLock) { state.busy = null; }
            refreshNow();
            report(ok ? "已保存：新提交使用 " + finalName + " <" + finalEmail + ">" : "无法保存 git 身份", !ok);
        });
    }

    private boolean setGitIdentityNow(String name, String email) {
        if (name == null || name.trim().isEmpty() || email == null || email.trim().isEmpty()) return false;
        UbuntuShell.Result result = UbuntuShell.exec(context,
                "git config --global user.name " + q(name.trim())
                        + " && git config --global user.email " + q(email.trim()), 20, false, null);
        return result.exitCode == 0;
    }

    // ---------------- repositories ----------------

    public void loadRepos() {
        if (getState().reposLoading) return;
        worker.execute(() -> {
            synchronized (stateLock) {
                state.reposLoading = true;
                state.reposError = null;
            }
            publish();
            String jq = ".[] | {full_name, name, owner: .owner.login, description, private, fork, archived, "
                    + "html_url, clone_url, pushed_at, stargazers_count, language}";
            String command = "gh api --paginate "
                    + q("user/repos?per_page=100&sort=pushed&affiliation=owner,collaborator,organization_member")
                    + " --jq " + q(jq);
            UbuntuShell.Result result = UbuntuShell.exec(context, command, 120, false, null);
            if (result.exitCode != 0) {
                synchronized (stateLock) {
                    state.reposLoading = false;
                    state.reposError = lastLine(result.output);
                    if (state.reposError == null) state.reposError = "无法加载仓库（exit " + result.exitCode + "）";
                }
                publish();
                return;
            }
            List<Repo> repos = parseRepos(result.output);
            synchronized (stateLock) {
                state.repos = repos;
                state.reposLoading = false;
                state.reposLoaded = true;
                state.reposError = null;
            }
            publish();
        });
    }

    private static List<Repo> parseRepos(String text) {
        List<Repo> list = new ArrayList<>();
        String value = text == null ? "" : text.trim();
        if (value.isEmpty()) return list;
        if (value.startsWith("[")) {
            try {
                JSONArray array = new JSONArray(value);
                for (int i = 0; i < array.length(); i++) {
                    JSONObject o = array.optJSONObject(i);
                    if (o != null) list.add(parseRepo(o));
                }
            } catch (Throwable ignored) {}
            return distinct(list);
        }
        for (String line : value.split("\n")) {
            String part = line.trim();
            if (!part.startsWith("{")) continue;
            try {
                list.add(parseRepo(new JSONObject(part)));
            } catch (Throwable ignored) {}
        }
        return distinct(list);
    }

    private static List<Repo> distinct(List<Repo> repos) {
        List<Repo> result = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (Repo repo : repos) {
            if (!seen.contains(repo.fullName)) {
                seen.add(repo.fullName);
                result.add(repo);
            }
        }
        return result;
    }

    private static Repo parseRepo(JSONObject o) {
        String fullName = o.optString("full_name");
        String name = emptyToNull(o.optString("name"));
        String owner = emptyToNull(o.optString("owner"));
        if (name == null) name = fullName.contains("/") ? fullName.substring(fullName.indexOf('/') + 1) : fullName;
        if (owner == null) owner = fullName.contains("/") ? fullName.substring(0, fullName.indexOf('/')) : "";
        return new Repo(fullName, name, owner,
                emptyToNull(o.optString("description")),
                o.optBoolean("private"), o.optBoolean("fork"), o.optBoolean("archived"),
                emptyToNull(o.optString("html_url")),
                emptyToNull(o.optString("clone_url")),
                emptyToNull(o.optString("pushed_at")),
                o.optInt("stargazers_count"),
                emptyToNull(o.optString("language")));
    }

    // ---------------- clone ----------------

    public void cloneRepo(final String url, final String folder, final CloneListener listener) {
        if (url == null || url.trim().isEmpty()) {
            if (listener != null) listener.onFinished(false, null, "仓库地址为空");
            return;
        }
        final String repoUrl = url.trim();
        final String name = folder == null || folder.trim().isEmpty()
                ? repoNameOf(repoUrl) : folder.trim();
        if (name.isEmpty()) {
            if (listener != null) listener.onFinished(false, null, "无法从地址得到仓库名");
            return;
        }
        synchronized (stateLock) { state.busy = "正在克隆 " + name; }
        publish();
        worker.execute(() -> {
            UbuntuShell.Task task = null;
            StringBuilder output = new StringBuilder();
            try {
                String command = "mkdir -p /root && cd /root && git clone --progress "
                        + q(repoUrl) + " " + q(name);
                task = UbuntuShell.start(context, command, true);
                cloneTask = task;
                task.closeInput();
                java.io.BufferedReader reader = new java.io.BufferedReader(
                        new java.io.InputStreamReader(task.output()));
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                    if (listener != null) listener.onLine(line);
                }
                int exit = task.waitFor();
                boolean cancelled = task.isCancelled();
                boolean ok = exit == 0 && !cancelled;
                String path = ok ? "/root/" + name : null;
                String message = ok ? "已克隆到 " + path
                        : cancelled ? "已取消" : lastCloneLine(output.toString());
                if (listener != null) listener.onFinished(ok, path, message);
            } catch (Throwable failure) {
                String message = failure.getMessage() == null ? failure.toString() : failure.getMessage();
                if (listener != null) listener.onFinished(false, null, message);
            } finally {
                cloneTask = null;
                synchronized (stateLock) { state.busy = null; }
                publish();
            }
        });
    }

    public void cancelClone() {
        UbuntuShell.Task task = cloneTask;
        if (task != null) task.cancel();
    }

    // ---------------- helpers ----------------

    public static String shellQuote(String value) {
        return q(value);
    }

    private static String q(String value) {
        if (value == null) return "''";
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static String value(String text, String tag) {
        for (String line : text.split("\n")) {
            if (line.equals("@@" + tag)) return "";
            if (line.startsWith("@@" + tag + " ")) return line.substring(tag.length() + 3).trim();
        }
        return null;
    }

    private static String emptyToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed) || "(null)".equals(trimmed)) return null;
        return value;
    }

    private static String lastLine(String text) {
        if (text == null) return null;
        String[] lines = text.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            if (!line.isEmpty()) return line;
        }
        return null;
    }

    private static String firstErrorLine(String text) {
        if (text == null) return null;
        for (String line : text.split("\n")) {
            String value = line.trim();
            if (value.isEmpty()) continue;
            if (value.toLowerCase().contains("error") || value.toLowerCase().contains("bad credentials")) {
                return value;
            }
        }
        return lastLine(text);
    }

    private static String lastUsefulLine(String text) {
        if (text == null) return null;
        String[] lines = text.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            String lower = line.toLowerCase();
            if (lower.contains("clipboard") || lower.contains("one-time code")) continue;
            return line;
        }
        return null;
    }

    private static String lastCloneLine(String text) {
        if (text == null) return "git clone 失败";
        String[] lines = text.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            if (!line.isEmpty() && !line.contains("%")) return line;
        }
        return "git clone 失败";
    }

    private static String shorten(String text, int max) {
        if (text == null) return "";
        String value = text.trim().replace('\n', ' ');
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    public static String repoNameOf(String url) {
        String value = url == null ? "" : url.trim();
        if (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        int slash = value.lastIndexOf('/');
        String name = slash >= 0 ? value.substring(slash + 1) : value;
        if (name.endsWith(".git")) name = name.substring(0, name.length() - 4);
        return name;
    }
}
