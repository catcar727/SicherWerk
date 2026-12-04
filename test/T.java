import de.hitzler.sicherwerk.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

public class T {
    public static void main(String[] a) throws Exception {
        // MD4-/NT-Hash-Prüfung über Reflection (Md4 ist package-private)
        java.lang.reflect.Method m = Class.forName("de.hitzler.sicherwerk.Md4").getDeclaredMethod("hash", byte[].class);
        m.setAccessible(true);
        System.out.println("MD4('')       = " + hex((byte[]) m.invoke(null, new Object[]{new byte[0]})) + "  (soll 31d6cfe0d16ae931b73c59d7e0c089c0)");
        System.out.println("NT('password')= " + hex((byte[]) m.invoke(null, new Object[]{"password".getBytes(StandardCharsets.UTF_16LE)})) + "  (soll 8846f7eaee8fb117ad06bdd830b7586c)");
        if (a.length < 4) return;
        long t0 = System.currentTimeMillis();
        try (Smb2 s = new Smb2(a[0], a[1], a[2], a[3], "")) {
            s.connect(5000);
            System.out.println("verbunden");
            s.mkdirs("Handy/2025/03");
            byte[] data = new byte[Integer.parseInt(a.length > 4 ? a[4] : "300000")];
            new java.util.Random(7).nextBytes(data);
            long n = s.upload("Handy/2025/03/test.bin", new ByteArrayInputStream(data), data.length, null);
            System.out.println("hochgeladen: " + n + " Bytes");
            System.out.println("fileSize: " + s.fileSize("Handy/2025/03/test.bin") + " / fehlend: " + s.fileSize("Handy/2025/03/nix.bin"));
            s.upload("Handy/2025/03/test.bin", new ByteArrayInputStream(data), data.length, null);
            System.out.println("überschrieben ok");
        }
        System.out.println("ms: " + (System.currentTimeMillis() - t0));
    }
    static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format("%02x", x)); return s.toString(); }
}
