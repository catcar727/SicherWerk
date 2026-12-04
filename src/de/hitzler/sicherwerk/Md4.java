package de.hitzler.sicherwerk;

/** MD4 (RFC 1320) – wird für den NTLM-Hash gebraucht; Android liefert keinen MD4-Provider mit. */
final class Md4 {
    private Md4() {}

    static byte[] hash(byte[] in) {
        int len = in.length;
        int padLen = ((len + 8) / 64 + 1) * 64;
        byte[] m = new byte[padLen];
        System.arraycopy(in, 0, m, 0, len);
        m[len] = (byte) 0x80;
        long bits = (long) len * 8;
        for (int i = 0; i < 8; i++) m[padLen - 8 + i] = (byte) (bits >>> (8 * i));

        int a = 0x67452301, b = 0xefcdab89, c = 0x98badcfe, d = 0x10325476;
        int[] x = new int[16];
        for (int off = 0; off < padLen; off += 64) {
            for (int i = 0; i < 16; i++) {
                int j = off + i * 4;
                x[i] = (m[j] & 0xff) | (m[j + 1] & 0xff) << 8 | (m[j + 2] & 0xff) << 16 | (m[j + 3] & 0xff) << 24;
            }
            int aa = a, bb = b, cc = c, dd = d;
            // Runde 1
            int[] s1 = {3, 7, 11, 19};
            for (int i = 0; i < 16; i++) {
                int k = i;
                int t = a + f(b, c, d) + x[k];
                a = d; d = c; c = b; b = Integer.rotateLeft(t, s1[i % 4]);
            }
            // Runde 2
            int[] s2 = {3, 5, 9, 13};
            int[] k2 = {0, 4, 8, 12, 1, 5, 9, 13, 2, 6, 10, 14, 3, 7, 11, 15};
            for (int i = 0; i < 16; i++) {
                int t = a + g(b, c, d) + x[k2[i]] + 0x5a827999;
                a = d; d = c; c = b; b = Integer.rotateLeft(t, s2[i % 4]);
            }
            // Runde 3
            int[] s3 = {3, 9, 11, 15};
            int[] k3 = {0, 8, 4, 12, 2, 10, 6, 14, 1, 9, 5, 13, 3, 11, 7, 15};
            for (int i = 0; i < 16; i++) {
                int t = a + h(b, c, d) + x[k3[i]] + 0x6ed9eba1;
                a = d; d = c; c = b; b = Integer.rotateLeft(t, s3[i % 4]);
            }
            a += aa; b += bb; c += cc; d += dd;
        }
        byte[] out = new byte[16];
        int[] r = {a, b, c, d};
        for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) out[i * 4 + j] = (byte) (r[i] >>> (8 * j));
        return out;
    }

    private static int f(int x, int y, int z) { return (x & y) | (~x & z); }
    private static int g(int x, int y, int z) { return (x & y) | (x & z) | (y & z); }
    private static int h(int x, int y, int z) { return x ^ y ^ z; }
}
