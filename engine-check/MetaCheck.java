import com.sharpscale.meta.*;
import java.io.*;
import java.nio.file.*;

/** For every (source file) x (encoded output file) pair, run the real MetaWriter and save the result. */
public class MetaCheck {
    public static void main(String[] a) throws Exception {
        String dir = a[0];
        String[] srcs = {"src.jpg", "src.png", "src.webp"};
        String[][] encs = {{"enc.jpg", "JPEG"}, {"enc.png", "PNG"}, {"enc_lossy.webp", "WEBP"}, {"enc_lossless.webp", "WEBP"}, {"enc_alpha.webp", "WEBP"}};
        for (String s : srcs) {
            Meta m;
            try (InputStream in = new FileInputStream(dir + "/" + s)) { m = MetaReader.read(in); }
            System.out.println("READ " + s + " container=" + m.container + " exif=" + m.hasExif() + " xmp=" + m.hasXmp()
                + " iptc=" + m.hasIptc() + " creds=" + m.credentials.size());
            for (String[] e : encs) {
                MetaWriter.Options o = new MetaWriter.Options();
                o.width = 640; o.height = 480; o.hasAlpha = e[0].contains("alpha");
                File outFile = new File(dir + "/out_" + s.replace('.', '_') + "__" + e[0]);
                MetaWriter.Result r;
                try (InputStream in = new FileInputStream(dir + "/" + e[0]);
                     OutputStream os = new BufferedOutputStream(new FileOutputStream(outFile))) {
                    r = MetaWriter.transfer(in, os, Container.valueOf(e[1]), m, o);
                }
                System.out.println("WROTE " + outFile.getName() + " kept=[" + r.keptSummary() + "] notes=" + r.notes);
            }
        }
        // metadata off must give a byte-identical copy
        MetaWriter.Options off = new MetaWriter.Options();
        off.keepMetadata = false; off.keepCredentials = false; off.width = 640; off.height = 480;
        Meta m; try (InputStream in = new FileInputStream(dir + "/src.jpg")) { m = MetaReader.read(in); }
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (InputStream in = new FileInputStream(dir + "/enc.jpg")) { MetaWriter.transfer(in, bo, Container.JPEG, m, off); }
        System.out.println("OFF identical=" + java.util.Arrays.equals(bo.toByteArray(), Files.readAllBytes(Paths.get(dir + "/enc.jpg"))));
    }
}
