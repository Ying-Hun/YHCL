package com.deepslate.yhcl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Minecraft 服务器列表 Ping（Server List Ping 协议，status 状态）：
 * TCP 握手 → status request → 解析 Motd / 在线人数 / 版本 / 延迟。
 * 未压缩包格式（protocol -1 兼容 1.7~1.21 全版本服务器）。
 */
public final class ServerPing {

    private ServerPing() {}

    /**
     * ping 结果：ok=false 时 error 为失败原因（超时/拒绝/协议异常等）
     *
     * @param motd     服务器 Motd（description 已拍平成纯文本）
     * @param players  在线人数，形如 "3/20"
     * @param version  服务端版本名，如 "1.20.4"
     * @param latencyMs 连接建立到收到响应的耗时
     */
    public record PingResult(boolean ok, int latencyMs, String motd, String players, String version, String error) {}

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** ping 指定地址（"host"、"host:port"，缺省端口 25565） */
    public static PingResult ping(String address, int timeoutMs) {
        String host = address == null ? "" : address.trim();
        int port = 25565;
        int i = host.lastIndexOf(':');
        if (i > 0) {
            try {
                port = Integer.parseInt(host.substring(i + 1).trim());
                host = host.substring(0, i).trim();
            } catch (NumberFormatException ignored) { }   // 非端口后缀：整体当域名（IPv6 场景少见，保持简单）
        }
        if (host.isEmpty()) return new PingResult(false, 0, "", "", "", "地址为空");
        long t0 = System.currentTimeMillis();
        try (Socket sock = new Socket()) {
            sock.connect(new InetSocketAddress(host, port), timeoutMs);
            sock.setSoTimeout(timeoutMs);
            OutputStream out = sock.getOutputStream();
            InputStream in = sock.getInputStream();

            // Handshake：packet id 0x00 + protocol(-1 不校验) + host + port + next state(1=status)
            ByteArrayOutputStream hs = new ByteArrayOutputStream();
            writeVarInt(hs, 0x00);
            writeVarInt(hs, -1);
            byte[] hostB = host.getBytes(StandardCharsets.UTF_8);
            writeVarInt(hs, hostB.length);
            hs.write(hostB);
            hs.write((port >> 8) & 0xFF);   // 端口：unsigned short，大端两字节（ByteArrayOutputStream 无 writeShort）
            hs.write(port & 0xFF);
            writeVarInt(hs, 1);
            writeVarInt(out, hs.size());
            hs.writeTo(out);

            // Status Request：length=1 + packet id 0x00
            writeVarInt(out, 1);
            writeVarInt(out, 0x00);
            out.flush();

            // Response：length + packet id 0x00 + json(utf8 string)
            readVarInt(in);              // 包长度（不使用，按内容读即可）
            int id = readVarInt(in);
            if (id != 0x00) return new PingResult(false, (int) (System.currentTimeMillis() - t0), "", "", "", "协议异常（packet id=" + id + "）");
            int jsonLen = readVarInt(in);
            byte[] jsonB = in.readNBytes(jsonLen);
            if (jsonB.length < jsonLen) throw new EOFException("响应被截断");
            int latency = (int) (System.currentTimeMillis() - t0);

            JsonNode root = MAPPER.readTree(jsonB);
            String motd = extractText(root.path("description"));
            String players = root.path("players").path("online").asInt(-1) >= 0
                    ? root.path("players").path("online").asInt() + "/" + root.path("players").path("max").asInt()
                    : "";
            String ver = root.path("version").path("name").asText("");
            return new PingResult(true, latency, motd, players, ver, "");
        } catch (Exception e) {
            int elapsed = (int) (System.currentTimeMillis() - t0);
            String msg = e instanceof java.net.SocketTimeoutException ? "连接超时"
                    : e instanceof java.net.ConnectException ? "连接被拒绝"
                    : e.getMessage() != null && !e.getMessage().isBlank() ? e.getMessage()
                    : e.getClass().getSimpleName();
            return new PingResult(false, elapsed, "", "", "", msg);
        }
    }

    /** description 可能是纯文本、{text,extra} 富文本对象——全部拍平成一行纯文本 */
    private static String extractText(JsonNode d) {
        if (d == null || d.isMissingNode() || d.isNull()) return "";
        if (d.isTextual()) return d.asText();
        StringBuilder sb = new StringBuilder();
        if (d.hasNonNull("text")) sb.append(d.path("text").asText(""));
        if (d.has("extra")) {
            for (JsonNode e : d.path("extra")) {
                if (e.isTextual()) sb.append(e.asText());
                else if (e.hasNonNull("text")) sb.append(e.path("text").asText(""));
            }
        }
        return sb.toString();
    }

    private static void writeVarInt(OutputStream out, int value) throws IOException {
        while ((value & ~0x7F) != 0) {
            out.write((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        out.write(value);
    }

    private static int readVarInt(InputStream in) throws IOException {
        int value = 0, shift = 0, b;
        do {
            b = in.read();
            if (b < 0) throw new EOFException();
            value |= (b & 0x7F) << shift;
            shift += 7;
            if (shift > 35) throw new IOException("VarInt 过长");
        } while ((b & 0x80) != 0);
        return value;
    }
}
