package com.deepslate.yhcl;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * 陶瓦联机工具按需下载（frpc 仍内嵌在安装包里，不走这里）。
 * 优先 Gitee 国内镜像，其次 GitHub 加速代理，最后直连。
 */
final class ToolDownloader {

    private ToolDownloader() {}

    /** 下载进度回调：begin 给总大小，advance 报告累计字节；advance 抛异常即中止（取消/暂停） */
    interface Progress {
        void begin(long totalBytes);
        void advance(long bytes) throws IOException;
    }

    private static final String TERRA_VERSION = "0.4.2";
    private static final String TERRA_FILE = "terracotta-" + TERRA_VERSION + "-windows-x86_64-pkg.tar.gz";
    private static final String TERRA_GH = "https://github.com/burningtnt/Terracotta/releases/download/v"
            + TERRA_VERSION + "/" + TERRA_FILE;
    private static final List<String> TERRA_URLS = List.of(
            // Gitee 官方国内镜像：实测约 430KB/s，比 GitHub 代理快数倍
            "https://gitee.com/burningtnt/Terracotta/releases/download/v" + TERRA_VERSION + "/" + TERRA_FILE,
            "https://gh-proxy.com/" + TERRA_GH,
            "https://ghfast.top/" + TERRA_GH,
            TERRA_GH);

    /** 自动下载失败时给用户打开的下载页 */
    static final String TERRA_DOWNLOAD_PAGE = "https://gitee.com/burningtnt/Terracotta/releases";

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            // 部分镜像对 HTTP/2 请求返回 567，固定走 HTTP/1.1
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    /**
     * 下载并解出陶瓦工具到 dir：terracotta.exe + VCRUNTIME140.DLL。
     * Release 包是 tar.gz，里面自带版本号的 exe 会被重命名为 terracotta.exe。
     */
    static void downloadTerra(Path dir, Progress progress) throws IOException, InterruptedException {
        Files.createDirectories(dir);
        Path archive = dir.resolve("terracotta-download.tar.gz");
        try {
            if (!downloadFirst(TERRA_URLS, archive, progress)) {
                throw new IOException("所有下载源均不可用");
            }
            extractTarGz(archive, dir);
            if (!Files.isRegularFile(dir.resolve("terracotta.exe"))) {
                throw new IOException("安装包内未找到 terracotta.exe");
            }
        } finally {
            Files.deleteIfExists(archive);
        }
    }

    /** 依次尝试多个下载源，全部失败才返回 false */
    private static boolean downloadFirst(List<String> urls, Path dest, Progress progress)
            throws IOException, InterruptedException {
        IOException last = null;
        for (String url : urls) {
            Path tmp = dest.resolveSibling(dest.getFileName() + ".part");
            try {
                Files.deleteIfExists(tmp);
                try {
                    httpDownload(url, tmp, progress);
                } catch (IOException ex) {
                    if (ex.getMessage() != null && ex.getMessage().contains("下载已取消")) throw ex;
                    // 镜像的 WAF 可能拦截 Java 的 TLS 指纹（返回 HTML 挑战页），退回系统 curl
                    last = ex;
                    if (!curlDownload(url, tmp, progress)) throw ex;
                }
                if (Files.size(tmp) < 1_000_000) {
                    throw new IOException("下载内容异常（仅 " + Files.size(tmp) + " 字节）");
                }
                Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
                return true;
            } catch (IOException ex) {
                last = ex;
                try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
            }
        }
        if (last != null) throw last;
        return false;
    }

    private static void httpDownload(String url, Path tmp, Progress progress)
            throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(5))
                .header("User-Agent", "YHCL")
                .GET().build();
        HttpResponse<InputStream> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() != 200) {
            resp.body().close();
            throw new IOException("HTTP " + resp.statusCode());
        }
        long total = resp.headers().firstValueAsLong("Content-Length").orElse(0);
        progress.begin(total);
        long got = 0;
        byte[] buf = new byte[64 * 1024];
        try (InputStream in = resp.body();
             OutputStream out = Files.newOutputStream(tmp)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                got += n;
                progress.advance(got);
            }
        }
    }

    /** 用系统自带 curl（Win10 1803+）下载，轮询文件大小上报进度；失败返回 false */
    private static boolean curlDownload(String url, Path tmp, Progress progress) {
        String sysRoot = System.getenv("SystemRoot");
        Path curl = sysRoot == null ? Path.of("curl.exe") : Path.of(sysRoot, "System32", "curl.exe");
        if (!Files.isRegularFile(curl)) curl = Path.of("curl.exe");
        Process p = null;
        try {
            p = new ProcessBuilder(curl.toString(), "-fsSL",
                    "--connect-timeout", "15", "--max-time", "600",
                    "-o", tmp.toString(), url)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            boolean finished;
            while (!(finished = p.waitFor(300, java.util.concurrent.TimeUnit.MILLISECONDS))) {
                try {
                    if (Files.exists(tmp)) progress.advance(Files.size(tmp));
                } catch (IOException cancel) {
                    p.destroyForcibly();
                    return false;
                }
            }
            try {
                progress.advance(Files.size(tmp));
            } catch (IOException ignored) { }
            return p.exitValue() == 0;
        } catch (Exception ex) {
            if (p != null) p.destroyForcibly();
            System.out.println("curl 下载失败：" + ex.getMessage());
            return false;
        }
    }

    /** 极简 tar 解包（只处理 Release 里的 ustar / PAX 普通文件），.exe 统一改名为 terracotta.exe */
    private static void extractTarGz(Path tarGz, Path dir) throws IOException {
        try (InputStream in = new GZIPInputStream(Files.newInputStream(tarGz))) {
            byte[] header = new byte[512];
            byte[] buf = new byte[8192];
            String pendingName = null;
            while (true) {
                if (!readFully(in, header, 512)) return;
                boolean allZero = true;
                for (byte b : header) {
                    if (b != 0) { allZero = false; break; }
                }
                if (allZero) return;

                String name = cstring(header, 0, 100);
                String prefix = cstring(header, 345, 155);
                if (!prefix.isEmpty()) name = prefix + "/" + name;
                long size = parseOctal(header, 124, 12);
                int type = header[156] & 0xff;

                if (type == 'x' || type == 'g') {           // PAX 扩展头：取 path=
                    String pax = new String(readN(in, (int) size), StandardCharsets.UTF_8);
                    for (String line : pax.split("\n")) {
                        int eq = line.indexOf('=');
                        if (eq > 0 && line.substring(0, eq).endsWith("path")) {
                            pendingName = line.substring(eq + 1);
                        }
                    }
                    skipFully(in, pad(size));
                    continue;
                }
                if (type == 'L') {                          // GNU 长文件名
                    pendingName = new String(readN(in, (int) size), StandardCharsets.UTF_8).trim();
                    skipFully(in, pad(size));
                    continue;
                }
                if (pendingName != null) {
                    name = pendingName;
                    pendingName = null;
                }

                if (type == '0' || type == 0) {             // 普通文件
                    String fileName = name.substring(name.lastIndexOf('/') + 1);
                    if (fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".exe")) {
                        fileName = "terracotta.exe";
                    }
                    Path out = dir.resolve(fileName);
                    try (OutputStream os = Files.newOutputStream(out)) {
                        long left = size;
                        while (left > 0) {
                            int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                            if (n < 0) throw new IOException("tar 数据不完整");
                            os.write(buf, 0, n);
                            left -= n;
                        }
                    }
                } else {
                    skipFully(in, size);
                }
                skipFully(in, pad(size));
            }
        }
    }

    private static long pad(long size) {
        return (512 - size % 512) % 512;
    }

    private static String cstring(byte[] b, int off, int len) {
        int end = off;
        while (end < off + len && b[end] != 0) end++;
        return new String(b, off, end - off, StandardCharsets.UTF_8).trim();
    }

    private static long parseOctal(byte[] b, int off, int len) {
        String s = cstring(b, off, len);
        if (s.isEmpty()) return 0;
        try {
            return Long.parseLong(s, 8);
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static boolean readFully(InputStream in, byte[] buf, int len) throws IOException {
        int done = 0;
        while (done < len) {
            int n = in.read(buf, done, len - done);
            if (n < 0) return false;
            done += n;
        }
        return true;
    }

    private static byte[] readN(InputStream in, int len) throws IOException {
        byte[] data = new byte[len];
        int done = 0;
        while (done < len) {
            int n = in.read(data, done, len - done);
            if (n < 0) throw new IOException("tar 数据不完整");
            done += n;
        }
        return data;
    }

    private static void skipFully(InputStream in, long len) throws IOException {
        long left = len;
        while (left > 0) {
            long n = in.skip(left);
            if (n <= 0) {
                if (in.read() < 0) throw new IOException("tar 数据不完整");
                left--;
            } else {
                left -= n;
            }
        }
    }
}
