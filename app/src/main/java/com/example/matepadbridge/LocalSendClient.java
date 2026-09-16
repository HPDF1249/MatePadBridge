package com.example.matepadbridge;

import android.content.*;
import android.net.*;
import android.net.wifi.WifiManager;
import android.os.Build;

import org.json.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;

public class LocalSendClient {
    public static final int PORT = 53317;
    public static final String GROUP = "224.0.0.167";
    private final Context context;
    private final String senderFingerprint;
    private final ExecutorService pool = Executors.newFixedThreadPool(20);

    public LocalSendClient(Context c) {
        context = c.getApplicationContext();
        senderFingerprint = context.getSharedPreferences("state", Context.MODE_PRIVATE)
                .getString("sender_fp", UUID.randomUUID().toString());
        context.getSharedPreferences("state", Context.MODE_PRIVATE)
                .edit().putString("sender_fp", senderFingerprint).apply();
    }

    public static class Peer {
        public String alias, model, fingerprint, protocol, ip;
        public int port;
        public String label() {
            String m = (model == null || model.isEmpty()) ? "" : " · " + model;
            return alias + m + " (" + ip + ")";
        }
    }

    public List<Peer> discover(long timeoutMs) {
        LinkedHashMap<String, Peer> found = new LinkedHashMap<>();
        long deadline = System.currentTimeMillis() + timeoutMs;

        WifiManager wm = (WifiManager) context.getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock lock = null;
        try {
            if (wm != null) {
                lock = wm.createMulticastLock("MatePadBridgeDiscovery");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
            multicastDiscover(found, Math.min(1600, timeoutMs));
        } catch (Exception ignored) {
        } finally {
            if (lock != null && lock.isHeld()) lock.release();
        }

        if (found.isEmpty() && System.currentTimeMillis() < deadline) {
            subnetScan(found, deadline - System.currentTimeMillis());
        }
        return new ArrayList<>(found.values());
    }

    private void multicastDiscover(Map<String,Peer> found, long waitMs) throws Exception {
        MulticastSocket sock = new MulticastSocket(PORT);
        sock.setReuseAddress(true);
        sock.setSoTimeout(250);
        InetAddress group = InetAddress.getByName(GROUP);
        try {
            sock.joinGroup(group);

            JSONObject ann = senderInfo();
            ann.put("announce", true);
            byte[] data = ann.toString().getBytes(StandardCharsets.UTF_8);
            DatagramPacket p = new DatagramPacket(data, data.length, group, PORT);
            sock.send(p);

            long end = System.currentTimeMillis() + waitMs;
            byte[] buf = new byte[8192];
            while (System.currentTimeMillis() < end) {
                try {
                    DatagramPacket r = new DatagramPacket(buf, buf.length);
                    sock.receive(r);
                    String txt = new String(r.getData(), r.getOffset(), r.getLength(), StandardCharsets.UTF_8);
                    JSONObject j = new JSONObject(txt);
                    String fp = j.optString("fingerprint", "");
                    if (fp.equals(senderFingerprint)) continue;
                    Peer peer = peerFromJson(j, r.getAddress().getHostAddress());
                    if (peer != null) found.put(peer.fingerprint + "@" + peer.ip, peer);
                } catch (SocketTimeoutException ignored) {}
            }
        } finally {
            try { sock.leaveGroup(group); } catch (Exception ignored) {}
            sock.close();
        }
    }

    private void subnetScan(Map<String,Peer> found, long remainingMs) {
        String local = getLocalIpv4();
        if (local == null) return;
        String[] q = local.split("\\.");
        if (q.length != 4) return;
        final String prefix = q[0] + "." + q[1] + "." + q[2] + ".";
        ArrayList<Future<Peer>> fs = new ArrayList<>();
        for (int n = 1; n <= 254; n++) {
            final String ip = prefix + n;
            if (ip.equals(local)) continue;
            fs.add(pool.submit(() -> probe(ip)));
        }
        long deadline = System.currentTimeMillis() + Math.min(remainingMs, 3000);
        for (Future<Peer> f : fs) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) break;
            try {
                Peer p = f.get(Math.min(left, 350), TimeUnit.MILLISECONDS);
                if (p != null) found.put(p.fingerprint + "@" + p.ip, p);
            } catch (Exception ignored) {}
        }
        for (Future<Peer> f : fs) if (!f.isDone()) f.cancel(true);
    }

    private Peer probe(String ip) {
        for (String protocol : new String[]{"https","http"}) {
            try {
                URL u = new URL(protocol + "://" + ip + ":" + PORT + "/api/localsend/v2/info");
                HttpURLConnection c = open(u, null);
                c.setConnectTimeout(180);
                c.setReadTimeout(280);
                c.setRequestMethod("GET");
                int code = c.getResponseCode();
                if (code == 200) {
                    JSONObject j = new JSONObject(readAll(c.getInputStream()));
                    Peer p = peerFromJson(j, ip);
                    p.protocol = protocol;
                    p.port = PORT;
                    if ("https".equals(protocol) && p.fingerprint != null && !p.fingerprint.isEmpty()) {
                        verifyHttpsFingerprint(c, p.fingerprint);
                    }
                    c.disconnect();
                    return p;
                }
                c.disconnect();
            } catch (Exception ignored) {}
        }
        return null;
    }

    public boolean isReachable(Peer p) {
        if (p == null || p.ip == null) return false;
        try {
            URL u = new URL(p.protocol + "://" + p.ip + ":" + p.port + "/api/localsend/v2/info");
            HttpURLConnection c = open(u, p);
            c.setConnectTimeout(500);
            c.setReadTimeout(800);
            c.setRequestMethod("GET");
            int code = c.getResponseCode();
            if (code == 200 && "https".equals(p.protocol) && p.fingerprint != null) {
                verifyHttpsFingerprint(c, p.fingerprint);
            }
            c.disconnect();
            return code == 200;
        } catch (Exception e) {
            return false;
        }
    }

    public void send(Peer peer, Uri uri, String name, String mime,
                     Progress progress) throws Exception {
        if (peer == null) throw new IOException("没有目标设备");

        long size = querySize(uri);
        if (size <= 0) throw new IOException("无法读取照片");

        String fileId = UUID.randomUUID().toString();

        JSONObject file = new JSONObject();
        file.put("id", fileId);
        file.put("fileName", name);
        file.put("size", size);
        file.put("fileType", mime == null ? "image/jpeg" : mime);

        JSONObject files = new JSONObject();
        files.put(fileId, file);

        JSONObject body = new JSONObject();
        body.put("info", senderInfo());
        body.put("files", files);

        URL prepUrl = new URL(peer.protocol + "://" + peer.ip + ":" + peer.port +
                "/api/localsend/v2/prepare-upload");
        HttpURLConnection prep = open(prepUrl, peer);
        prep.setConnectTimeout(2500);
        prep.setReadTimeout(65000); // receiver may show its own accept dialog
        prep.setRequestMethod("POST");
        prep.setDoOutput(true);
        prep.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        byte[] json = body.toString().getBytes(StandardCharsets.UTF_8);
        prep.setFixedLengthStreamingMode(json.length);
        try (OutputStream os = prep.getOutputStream()) { os.write(json); }

        int code = prep.getResponseCode();
        if (code == 204) {
            prep.disconnect();
            progress.onProgress(100);
            return;
        }
        if (code != 200) {
            String err = readError(prep);
            prep.disconnect();
            throw new IOException("MatePad 拒绝或未接受发送 (" + code + ")" +
                    (err.isEmpty() ? "" : ": " + err));
        }
        if ("https".equals(peer.protocol) && peer.fingerprint != null) {
            verifyHttpsFingerprint(prep, peer.fingerprint);
        }

        JSONObject resp = new JSONObject(readAll(prep.getInputStream()));
        prep.disconnect();
        String sessionId = resp.getString("sessionId");
        String token = resp.getJSONObject("files").getString(fileId);

        String qs = "sessionId=" + enc(sessionId) + "&fileId=" + enc(fileId) +
                "&token=" + enc(token);
        URL uploadUrl = new URL(peer.protocol + "://" + peer.ip + ":" + peer.port +
                "/api/localsend/v2/upload?" + qs);

        HttpURLConnection up = open(uploadUrl, peer);
        up.setConnectTimeout(2500);
        up.setReadTimeout(65000);
        up.setRequestMethod("POST");
        up.setDoOutput(true);
        up.setRequestProperty("Content-Type", "application/octet-stream");
        up.setFixedLengthStreamingMode(size);

        try (InputStream in = context.getContentResolver().openInputStream(uri);
             OutputStream out = up.getOutputStream()) {
            if (in == null) throw new IOException("无法打开照片");
            byte[] buf = new byte[128 * 1024];
            long sent = 0;
            int n, last = -1;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                sent += n;
                int pct = (int)Math.min(99, sent * 100 / size);
                if (pct != last && (pct % 5 == 0 || pct > 95)) {
                    last = pct;
                    progress.onProgress(pct);
                }
            }
        }

        int upCode = up.getResponseCode();
        if ("https".equals(peer.protocol) && peer.fingerprint != null) {
            verifyHttpsFingerprint(up, peer.fingerprint);
        }
        if (upCode < 200 || upCode >= 300) {
            String err = readError(up);
            up.disconnect();
            throw new IOException("上传失败 (" + upCode + ")" +
                    (err.isEmpty() ? "" : ": " + err));
        }
        up.disconnect();
        progress.onProgress(100);
    }

    private JSONObject senderInfo() throws JSONException {
        JSONObject j = new JSONObject();
        j.put("alias", "MatePad Bridge");
        j.put("version", "2.0");
        j.put("deviceModel", Build.MANUFACTURER + " " + Build.MODEL);
        j.put("deviceType", "mobile");
        j.put("fingerprint", senderFingerprint);
        j.put("port", PORT);
        j.put("protocol", "http");
        j.put("download", false);
        return j;
    }

    private Peer peerFromJson(JSONObject j, String ip) {
        String alias = j.optString("alias", "");
        String fp = j.optString("fingerprint", "");
        if (alias.isEmpty() || fp.isEmpty()) return null;
        Peer p = new Peer();
        p.alias = alias;
        p.model = j.optString("deviceModel", "");
        p.fingerprint = fp;
        p.protocol = j.optString("protocol", "https");
        p.port = j.optInt("port", PORT);
        p.ip = ip;
        return p;
    }

    private String getLocalIpv4() {
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return null;
        Network n = cm.getActiveNetwork();
        if (n == null) return null;
        LinkProperties lp = cm.getLinkProperties(n);
        if (lp == null) return null;
        for (LinkAddress la : lp.getLinkAddresses()) {
            InetAddress a = la.getAddress();
            if (a instanceof Inet4Address && !a.isLoopbackAddress()) return a.getHostAddress();
        }
        return null;
    }

    private long querySize(Uri uri) {
        try (android.database.Cursor c = context.getContentResolver().query(
                uri, new String[]{android.provider.MediaStore.MediaColumns.SIZE},
                null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getLong(0);
        } catch (Exception ignored) {}
        return -1;
    }

    private HttpURLConnection open(URL u, Peer peer) throws Exception {
        URLConnection raw = u.openConnection();
        if (!(raw instanceof HttpsURLConnection)) return (HttpURLConnection) raw;

        TrustManager[] trust = new TrustManager[]{ new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            public void checkClientTrusted(X509Certificate[] c, String a) {}
            public void checkServerTrusted(X509Certificate[] c, String a) {}
        }};
        SSLContext sc = SSLContext.getInstance("TLS");
        sc.init(null, trust, new SecureRandom());
        HttpsURLConnection h = (HttpsURLConnection) raw;
        h.setSSLSocketFactory(sc.getSocketFactory());
        h.setHostnameVerifier((hostname, session) -> true);
        return h;
    }

    private void verifyHttpsFingerprint(HttpURLConnection c, String expected) throws Exception {
        if (!(c instanceof HttpsURLConnection) || expected == null || expected.isEmpty()) return;
        Certificate[] certs = ((HttpsURLConnection)c).getServerCertificates();
        if (certs == null || certs.length == 0) throw new SSLPeerUnverifiedException("无服务器证书");
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        String actual = hex(md.digest(certs[0].getEncoded()));
        String want = normalizeFp(expected);
        if (!actual.equals(want)) throw new SSLPeerUnverifiedException("LocalSend 指纹不匹配");
    }

    private static String normalizeFp(String s) {
        return s.replace(":", "").replace("-", "").toLowerCase(Locale.ROOT);
    }
    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x));
        return sb.toString();
    }
    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }
    private static String readAll(InputStream in) throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            return sb.toString();
        }
    }
    private static String readError(HttpURLConnection c) {
        try {
            InputStream in = c.getErrorStream();
            return in == null ? "" : readAll(in);
        } catch (Exception e) { return ""; }
    }

    public interface Progress { void onProgress(int percent); }
}
