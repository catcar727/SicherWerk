package de.hitzler.sicherwerk;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Minimaler SMB2-Client (Dialekt 2.0.2 / 2.1, NTLMv2) nur zum Hochladen von Dateien.
 * Reines Java ohne Zusatzbibliothek. Kein Verschlüsseln, kein SMB3 – dafür kleiner und prüfbar.
 */
public class Smb2 implements AutoCloseable {
    public static class SmbException extends IOException {
        public final long status;
        public SmbException(String m, long status) { super(m); this.status = status; }
    }

    public interface Progress { boolean onBytes(long done); }

    private static final long ST_OK = 0, ST_PENDING = 0x103L, ST_MORE = 0xC0000016L;
    private static final int CMD_NEGOTIATE = 0, CMD_SESSION = 1, CMD_LOGOFF = 2, CMD_TREE = 3, CMD_TREE_DISC = 4,
            CMD_CREATE = 5, CMD_CLOSE = 6, CMD_WRITE = 9;
    private int writeChunk = 65536;
    private static final int WINDOW = 8;      // so viele Schreibanfragen gleichzeitig unterwegs
    private int credit = 1;                  // vom Server gewährte, noch nicht verbrauchte Anfragen

    private final String host, share, user, pass, domain;
    private Socket sock;
    private InputStream in;
    private OutputStream out;
    private long msgId = 0, sessionId = 0;
    private int treeId = 0, dialect = 0;
    private boolean signing = false;
    private byte[] signKey;
    private final SecureRandom rnd = new SecureRandom();
    private final Set<String> knownDirs = new HashSet<>();
    private boolean connected = false;

    public Smb2(String host, String share, String user, String pass, String domain) {
        this.host = host; this.share = share; this.user = user == null ? "" : user;
        this.pass = pass == null ? "" : pass; this.domain = domain == null ? "" : domain;
    }

    // ------------------------------------------------------------------ Verbindung
    public void connect(int timeoutMs) throws IOException {
        sock = new Socket();
        sock.connect(new InetSocketAddress(host, 445), timeoutMs);
        sock.setSoTimeout(30000);
        sock.setTcpNoDelay(true);
        in = sock.getInputStream();
        out = sock.getOutputStream();
        negotiate();
        sessionSetup();
        treeConnect();
        connected = true;
    }

    @Override public void close() {
        try {
            if (connected) {
                try { send(CMD_TREE_DISC, body(4, 4, 0), 1, signing); recv(); } catch (Exception ignored) {}
                try { send(CMD_LOGOFF, body(4, 4, 0), 1, signing); recv(); } catch (Exception ignored) {}
            }
        } finally {
            connected = false;
            try { if (sock != null) sock.close(); } catch (IOException ignored) {}
        }
    }

    private static byte[] body(int structSize, int len, int ignored) {
        byte[] b = new byte[len];
        le16(b, 0, structSize);
        return b;
    }

    // ------------------------------------------------------------------ Datei-Operationen
    /** Legt alle Ordner des Pfads (Backslash oder Slash getrennt) an, falls nötig. */
    public void mkdirs(String dir) throws IOException {
        String p = norm(dir);
        if (p.isEmpty()) return;
        StringBuilder cur = new StringBuilder();
        for (String part : p.split("\\\\")) {
            if (part.isEmpty()) continue;
            if (cur.length() > 0) cur.append('\\');
            cur.append(part);
            String key = cur.toString();
            if (knownDirs.contains(key)) continue;
            byte[] fid;
            try {
                fid = create(key, 0x00100081, 0x10, 1, 0x01, 7);          // vorhanden?
            } catch (SmbException e) {
                if (e.status != 0xC0000034L && e.status != 0xC000003AL && e.status != 0xC000000FL) throw e;
                fid = create(key, 0x00100081, 0x10, 2, 0x01, 7);          // sonst anlegen
            }
            closeHandle(fid);
            knownDirs.add(key);
        }
    }

    /** Größe einer vorhandenen Datei oder -1, wenn sie nicht existiert. */
    public long fileSize(String path) throws IOException {
        try {
            long[] size = new long[1];
            byte[] fid = createRaw(norm(path), 0x00100080, 0x80, 1, 0x40, 7, size);
            closeHandle(fid);
            return size[0];
        } catch (SmbException e) {
            if (e.status == 0xC0000034L || e.status == 0xC000003AL || e.status == 0xC0000033L || e.status == 0xC000000FL) return -1;
            throw e;
        }
    }

    /** Schreibt einen Stream als Datei (überschreibt vorhandene). Liefert geschriebene Bytes. */
    public long upload(String path, InputStream data, long expected, Progress p) throws IOException {
        byte[] fid = create(norm(path), 0x00120196, 0x80, 5, 0x40, 3);
        long off = 0, acked = 0;
        boolean ok = false;
        // Mehrere Schreibanfragen gleichzeitig unterwegs (Fenster). Jede Antwort wird einzeln geprüft.
        java.util.ArrayDeque<long[]> pend = new java.util.ArrayDeque<>();   // {Nachrichten-ID, Bytes}
        try {
            byte[] buf = new byte[writeChunk];
            int n;
            while ((n = readFull(data, buf)) > 0) {
                while (pend.size() >= WINDOW || (credit < 1 && !pend.isEmpty())) acked += collect(pend);
                if (credit < 1) throw new IOException("Server gewährt keine Anfragen mehr");
                long id = msgId;
                write(fid, off, buf, n);
                pend.add(new long[]{id, n});
                off += n;
                if (p != null && !p.onBytes(off)) throw new IOException("abgebrochen");
            }
            while (!pend.isEmpty()) acked += collect(pend);
            if (p != null) p.onBytes(acked);
            ok = true;
        } catch (IOException e) {
            if (!pend.isEmpty()) {          // Antworten stehen noch aus: Verbindung nicht weiterverwenden
                try { sock.close(); } catch (IOException ignored) { }
                connected = false;
                throw new IOException(e.getMessage() == null ? "Übertragung unterbrochen" : e.getMessage());
            }
            throw e;
        } finally {
            if (connected) {
                try { closeHandle(fid); } catch (IOException e) { if (ok) throw e; }
            }
        }
        if (expected >= 0 && off != expected) throw new IOException("Größe passt nicht: " + off + " statt " + expected);
        if (acked != off) throw new IOException("Nicht alle Daten bestätigt: " + acked + " von " + off);
        long have = fileSize(path);       // zur Sicherheit: Server muss exakt die gesendete Größe melden
        if (have != off) throw new IOException("Größe auf dem Server stimmt nicht: " + have + " statt " + off);
        return off;
    }

    /** Nimmt eine Schreib-Antwort an, ordnet sie ihrer Anfrage zu und prüft sie. Liefert die bestätigten Bytes. */
    private long collect(java.util.ArrayDeque<long[]> pend) throws IOException {
        Msg r = recv();
        long id = le64(r.d, 24);
        long[] hit = null;
        for (long[] x : pend) if (x[0] == id) { hit = x; break; }
        if (hit == null) throw new IOException("Unerwartete Antwort vom Server");
        pend.remove(hit);
        r.expect(ST_OK, "Schreiben");
        long cnt = le32u(r.d, 64 + 4);
        if (cnt != hit[1]) throw new IOException("Server hat nur " + cnt + " von " + hit[1] + " Bytes angenommen");
        return hit[1];
    }

    private static int readFull(InputStream s, byte[] b) throws IOException {
        int t = 0;
        while (t < b.length) {
            int r = s.read(b, t, b.length - t);
            if (r < 0) break;
            t += r;
        }
        return t;
    }

    private static String norm(String p) {
        if (p == null) return "";
        String s = p.replace('/', '\\');
        while (s.startsWith("\\")) s = s.substring(1);
        while (s.endsWith("\\")) s = s.substring(0, s.length() - 1);
        return s;
    }

    // ------------------------------------------------------------------ SMB2-Befehle
    private void negotiate() throws IOException {
        byte[] b = new byte[36 + 4];
        le16(b, 0, 36);
        le16(b, 2, 2);                 // zwei Dialekte
        le16(b, 4, 1);                 // Signieren möglich
        byte[] guid = new byte[16];
        rnd.nextBytes(guid);
        System.arraycopy(guid, 0, b, 12, 16);
        le16(b, 36, 0x0202);
        le16(b, 38, 0x0210);
        send(CMD_NEGOTIATE, b, 0, false);
        Msg r = recv();
        r.expect(ST_OK, "Aushandeln");
        dialect = u16(r.d, 64 + 4);
        if (dialect != 0x0202 && dialect != 0x0210)
            throw new IOException("Server nutzt nur SMB 3 oder höher – bitte SMB 2.1 am Server erlauben");
        int secMode = u16(r.d, 64 + 2);
        signing = (secMode & 0x02) != 0;
        long maxWrite = le32u(r.d, 64 + 36);
        if (maxWrite > 0 && maxWrite < writeChunk) writeChunk = (int) Math.max(4096, maxWrite);
    }

    private void sessionSetup() throws IOException {
        byte[] t1 = Ntlm.negotiate();
        byte[] tok = Spnego.init(t1);
        send(CMD_SESSION, sessionBody(tok), 1, false);
        Msg r = recv();
        if (r.status != ST_MORE) r.expect(ST_MORE, "Anmeldung");
        sessionId = r.sessionId;
        byte[] secBuf = r.sub(u16(r.d, 64 + 4) , u16(r.d, 64 + 6));
        byte[] t2 = Ntlm.findNtlm(secBuf);
        if (t2 == null) throw new IOException("Server antwortet ohne NTLM-Herausforderung");
        Ntlm.Result res = Ntlm.authenticate(t2, user, pass, domain, rnd);
        send(CMD_SESSION, sessionBody(Spnego.resp(res.token)), 1, false);
        Msg r2 = recv();
        if (r2.status == 0xC000006DL || r2.status == 0xC000006AL || r2.status == 0xC0000022L)
            throw new SmbException("Benutzername oder Passwort stimmen nicht", r2.status);
        r2.expect(ST_OK, "Anmeldung");
        int flags = u16(r2.d, 64 + 2);
        if ((flags & 0x01) != 0 || (flags & 0x02) != 0) signing = false;   // Gast/anonym: kein Schlüssel
        signKey = res.sessionKey;
    }

    private byte[] sessionBody(byte[] tok) {
        byte[] b = new byte[24 + tok.length];
        le16(b, 0, 25);
        b[2] = 0;
        b[3] = 1;                       // Signieren möglich
        le16(b, 12, 64 + 24);
        le16(b, 14, tok.length);
        System.arraycopy(tok, 0, b, 24, tok.length);
        return b;
    }

    private void treeConnect() throws IOException {
        byte[] path = ("\\\\" + host + "\\" + share).getBytes(StandardCharsets.UTF_16LE);
        byte[] b = new byte[8 + path.length];
        le16(b, 0, 9);
        le16(b, 4, 64 + 8);
        le16(b, 6, path.length);
        System.arraycopy(path, 0, b, 8, path.length);
        send(CMD_TREE, b, 1, signing);
        Msg r = recv();
        if (r.status == 0xC00000CCL) throw new SmbException("Freigabe „" + share + "“ gibt es auf dem Server nicht", r.status);
        if (r.status == 0xC0000022L) throw new SmbException("Kein Zugriff auf die Freigabe „" + share + "“", r.status);
        r.expect(ST_OK, "Freigabe verbinden");
        treeId = r.treeId;
    }

    private byte[] create(String name, int access, int attr, int disposition, int options, int shareAccess) throws IOException {
        return createRaw(name, access, attr, disposition, options, shareAccess, null);
    }

    private byte[] createRaw(String name, int access, int attr, int disposition, int options, int shareAccess, long[] sizeOut) throws IOException {
        byte[] nm = name.getBytes(StandardCharsets.UTF_16LE);
        byte[] b = new byte[56 + Math.max(nm.length, 1)];
        le16(b, 0, 57);
        b[3] = 0;
        le32(b, 4, 2);                  // Impersonation
        le32(b, 24, access);
        le32(b, 28, attr);
        le32(b, 32, shareAccess);
        le32(b, 36, disposition);
        le32(b, 40, options);
        le16(b, 44, 64 + 56);
        le16(b, 46, nm.length);
        System.arraycopy(nm, 0, b, 56, nm.length);
        send(CMD_CREATE, b, 1, signing);
        Msg r = recv();
        r.expect(ST_OK, "Öffnen von „" + name + "“");
        byte[] fid = new byte[16];
        System.arraycopy(r.d, 64 + 64, fid, 0, 16);
        if (sizeOut != null) sizeOut[0] = le64(r.d, 64 + 48);
        return fid;
    }

    private void closeHandle(byte[] fid) throws IOException {
        byte[] b = new byte[24];
        le16(b, 0, 24);
        System.arraycopy(fid, 0, b, 8, 16);
        send(CMD_CLOSE, b, 1, signing);
        Msg r = recv();
        r.expect(ST_OK, "Schließen");
    }

    /** Schickt eine Schreibanfrage ab, ohne auf die Antwort zu warten (siehe collect). */
    private void write(byte[] fid, long off, byte[] data, int n) throws IOException {
        byte[] b = new byte[48 + n];
        le16(b, 0, 49);
        le16(b, 2, 64 + 48);
        le32(b, 4, n);
        le64(b, 8, off);
        System.arraycopy(fid, 0, b, 16, 16);
        System.arraycopy(data, 0, b, 48, n);
        send(CMD_WRITE, b, 1 + (n - 1) / 65536, signing);
    }

    // ------------------------------------------------------------------ Transport
    private void send(int cmd, byte[] bodyBytes, int credits, boolean sign) throws IOException {
        int charge = 0;   // kein Large-MTU ausgehandelt: Credit-Charge 0, Nutzdaten höchstens 64 KB
        byte[] m = new byte[64 + bodyBytes.length];
        m[0] = (byte) 0xFE; m[1] = 'S'; m[2] = 'M'; m[3] = 'B';
        le16(m, 4, 64);
        le16(m, 6, charge);
        le16(m, 12, cmd);
        le16(m, 14, 64);                // angeforderte Credits
        le32(m, 16, sign ? 0x08 : 0);
        le64(m, 24, msgId);
        le32(m, 36, treeId);
        le64(m, 40, sessionId);
        System.arraycopy(bodyBytes, 0, m, 64, bodyBytes.length);
        if (sign && signKey != null) {
            try {
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(signKey, "HmacSHA256"));
                byte[] sig = mac.doFinal(m);
                System.arraycopy(sig, 0, m, 48, 16);
            } catch (Exception e) { throw new IOException("Signieren fehlgeschlagen", e); }
        }
        msgId += 1;
        credit -= 1;
        byte[] f = new byte[4 + m.length];
        f[1] = (byte) (m.length >> 16); f[2] = (byte) (m.length >> 8); f[3] = (byte) m.length;
        System.arraycopy(m, 0, f, 4, m.length);
        out.write(f);
        out.flush();
    }

    private class Msg {
        byte[] d; long status; long sessionId; int treeId;
        void expect(long want, String what) throws SmbException {
            if (status != want) throw new SmbException(what + " fehlgeschlagen (" + statusText(status) + ")", status);
        }
        byte[] sub(int off, int len) {
            if (len <= 0 || off < 0 || off + len > d.length) return new byte[0];
            byte[] r = new byte[len];
            System.arraycopy(d, off, r, 0, len);
            return r;
        }
    }

    private Msg recv() throws IOException {
        DataInputStream di = new DataInputStream(in);
        for (int guard = 0; guard < 20; guard++) {
            byte[] h = new byte[4];
            di.readFully(h);
            int len = (h[1] & 0xff) << 16 | (h[2] & 0xff) << 8 | (h[3] & 0xff);
            if (len < 64 || len > (16 << 20)) throw new IOException("Ungültige Serverantwort");
            byte[] m = new byte[len];
            di.readFully(m);
            if (m[0] != (byte) 0xFE) throw new IOException("Server spricht nicht SMB 2");
            Msg r = new Msg();
            r.d = m;
            r.status = le32u(m, 8);
            r.sessionId = le64(m, 40);
            r.treeId = (int) le32u(m, 36);
            credit += u16(m, 12);
            if (r.status == ST_PENDING) continue;
            return r;
        }
        throw new IOException("Server antwortet nicht");
    }

    static String statusText(long s) {
        if (s == 0xC0000022L) return "Zugriff verweigert";
        if (s == 0xC000006DL) return "Anmeldung abgelehnt";
        if (s == 0xC0000034L) return "nicht gefunden";
        if (s == 0xC000003AL) return "Pfad nicht gefunden";
        if (s == 0xC00000BAL) return "Ordner statt Datei";
        if (s == 0xC000007FL) return "Speicher voll";
        if (s == 0xC0000043L) return "Datei in Benutzung";
        return "0x" + Long.toHexString(s);
    }

    // ------------------------------------------------------------------ Bytes
    static void le16(byte[] b, int o, int v) { b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); }
    static void le32(byte[] b, int o, int v) { for (int i = 0; i < 4; i++) b[o + i] = (byte) (v >> (8 * i)); }
    static void le64(byte[] b, int o, long v) { for (int i = 0; i < 8; i++) b[o + i] = (byte) (v >> (8 * i)); }
    static int u16(byte[] b, int o) { return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8; }
    static long le32u(byte[] b, int o) { return (b[o] & 0xffL) | (b[o + 1] & 0xffL) << 8 | (b[o + 2] & 0xffL) << 16 | (b[o + 3] & 0xffL) << 24; }
    static long le64(byte[] b, int o) { long v = 0; for (int i = 7; i >= 0; i--) v = v << 8 | (b[o + i] & 0xffL); return v; }

    // ------------------------------------------------------------------ SPNEGO (nur das Nötigste)
    static final class Spnego {
        static byte[] init(byte[] ntlm) {
            byte[] oidNtlm = {0x06, 0x0a, 0x2b, 0x06, 0x01, 0x04, 0x01, (byte) 0x82, 0x37, 0x02, 0x02, 0x0a};
            byte[] mechTypes = der(0x30, oidNtlm);                       // SEQUENCE OF OID
            byte[] a0 = der(0xa0, mechTypes);                            // [0] mechTypes
            byte[] a2 = der(0xa2, der(0x04, ntlm));                      // [2] mechToken
            byte[] seq = der(0x30, cat(a0, a2));
            byte[] negInit = der(0xa0, seq);
            byte[] oidSpnego = {0x06, 0x06, 0x2b, 0x06, 0x01, 0x05, 0x05, 0x02};
            return der(0x60, cat(oidSpnego, negInit));
        }

        static byte[] resp(byte[] ntlm) {
            byte[] a2 = der(0xa2, der(0x04, ntlm));
            return der(0xa1, der(0x30, a2));
        }

        static byte[] der(int tag, byte[] c) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(tag);
            int l = c.length;
            if (l < 128) o.write(l);
            else if (l < 256) { o.write(0x81); o.write(l); }
            else { o.write(0x82); o.write(l >> 8); o.write(l); }
            o.write(c, 0, c.length);
            return o.toByteArray();
        }

        static byte[] cat(byte[]... p) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            for (byte[] x : p) o.write(x, 0, x.length);
            return o.toByteArray();
        }
    }

    // ------------------------------------------------------------------ NTLMv2
    static final class Ntlm {
        static final class Result { byte[] token; byte[] sessionKey; }
        private static final byte[] SIG = {'N', 'T', 'L', 'M', 'S', 'S', 'P', 0};

        static byte[] negotiate() {
            byte[] b = new byte[32];
            System.arraycopy(SIG, 0, b, 0, 8);
            le32(b, 8, 1);
            le32(b, 12, 0x20880205);        // Unicode, Target, NTLM, Extended Session Security, Target Info, 128 Bit
            return b;
        }

        static byte[] findNtlm(byte[] buf) {
            outer:
            for (int i = 0; i + 8 <= buf.length; i++) {
                for (int j = 0; j < 8; j++) if (buf[i + j] != SIG[j]) continue outer;
                byte[] r = new byte[buf.length - i];
                System.arraycopy(buf, i, r, 0, r.length);
                return r;
            }
            return null;
        }

        static Result authenticate(byte[] t2, String user, String pass, String domain, SecureRandom rnd) throws IOException {
            try {
                if (t2.length < 48 || le32u(t2, 8) != 2) throw new IOException("Ungültige NTLM-Antwort");
                long serverFlags = le32u(t2, 20);
                byte[] challenge = new byte[8];
                System.arraycopy(t2, 24, challenge, 0, 8);
                int tiLen = u16(t2, 40), tiOff = (int) le32u(t2, 44);
                byte[] targetInfo = new byte[0];
                if (tiLen > 0 && tiOff + tiLen <= t2.length) {
                    targetInfo = new byte[tiLen];
                    System.arraycopy(t2, tiOff, targetInfo, 0, tiLen);
                }
                byte[] ntHash = Md4.hash(pass.getBytes(StandardCharsets.UTF_16LE));
                byte[] ntlmV2 = hmac(ntHash, (user.toUpperCase() + domain).getBytes(StandardCharsets.UTF_16LE));

                byte[] ts = findTimestamp(targetInfo);
                if (ts == null) {
                    ts = new byte[8];
                    le64(ts, 0, (System.currentTimeMillis() + 11644473600000L) * 10000L);
                }
                byte[] cc = new byte[8];
                rnd.nextBytes(cc);
                ByteArrayOutputStream blob = new ByteArrayOutputStream();
                blob.write(new byte[]{1, 1, 0, 0, 0, 0, 0, 0}, 0, 8);
                blob.write(ts, 0, 8);
                blob.write(cc, 0, 8);
                blob.write(new byte[4], 0, 4);
                blob.write(targetInfo, 0, targetInfo.length);
                blob.write(new byte[4], 0, 4);
                byte[] temp = blob.toByteArray();
                byte[] proofIn = Spnego.cat(challenge, temp);
                byte[] proof = hmac(ntlmV2, proofIn);
                byte[] nt = Spnego.cat(proof, temp);
                byte[] lm = new byte[24];
                byte[] sessionKey = hmac(ntlmV2, proof);

                byte[] dom = domain.getBytes(StandardCharsets.UTF_16LE);
                byte[] usr = user.getBytes(StandardCharsets.UTF_16LE);
                byte[] ws = new byte[0];
                int base = 64;
                int oLm = base, oNt = oLm + lm.length, oDom = oNt + nt.length, oUsr = oDom + dom.length,
                        oWs = oUsr + usr.length, oKey = oWs + ws.length;
                byte[] m = new byte[oKey];
                System.arraycopy(SIG, 0, m, 0, 8);
                le32(m, 8, 3);
                sec(m, 12, lm.length, oLm);
                sec(m, 20, nt.length, oNt);
                sec(m, 28, dom.length, oDom);
                sec(m, 36, usr.length, oUsr);
                sec(m, 44, ws.length, oWs);
                sec(m, 52, 0, oKey);
                long flags = (0x20880205L & serverFlags) | 0x1L;
                le32(m, 60, (int) flags);
                System.arraycopy(lm, 0, m, oLm, lm.length);
                System.arraycopy(nt, 0, m, oNt, nt.length);
                System.arraycopy(dom, 0, m, oDom, dom.length);
                System.arraycopy(usr, 0, m, oUsr, usr.length);
                Result r = new Result();
                r.token = m;
                r.sessionKey = sessionKey;
                return r;
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException("NTLM-Fehler: " + e.getMessage(), e);
            }
        }

        private static void sec(byte[] b, int o, int len, int off) { le16(b, o, len); le16(b, o + 2, len); le32(b, o + 4, off); }

        private static byte[] findTimestamp(byte[] ti) {
            int p = 0;
            while (p + 4 <= ti.length) {
                int id = u16(ti, p), len = u16(ti, p + 2);
                if (id == 0) break;
                if (id == 7 && len == 8 && p + 4 + 8 <= ti.length) {
                    byte[] r = new byte[8];
                    System.arraycopy(ti, p + 4, r, 0, 8);
                    return r;
                }
                p += 4 + len;
            }
            return null;
        }

        static byte[] hmac(byte[] key, byte[] data) throws Exception {
            Mac m = Mac.getInstance("HmacMD5");
            m.init(new SecretKeySpec(key, "HmacMD5"));
            return m.doFinal(data);
        }
    }
}
