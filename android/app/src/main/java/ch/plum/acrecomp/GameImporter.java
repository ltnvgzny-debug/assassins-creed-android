package ch.plum.acrecomp;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.os.StatFs;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Copies the player's own Assassin's Creed installation into the app's storage.
 *
 * The APK carries no game data: the recompiled code is built from AssassinsCreed_Dx9.exe of
 * one specific build (SHA-256 below), and everything the game loads at run time -- the exe
 * image itself, its DLLs, the DataPC*.forge archives and the videos -- comes from the player's
 * copy, picked as a folder (Storage Access Framework) or as a ZIP of that folder. Only what the
 * game uses is copied: AssassinsCreed_Dx9.exe, the DLLs, DefaultBindings.map, *.forge, Resources/
 * and Videos/ (about 6.5 GB); installers, manuals and GOG support files are left out. Files that are already there with the
 * same size are kept, so an interrupted import continues where it stopped.
 */
final class GameImporter {
    /** AssassinsCreed_Dx9.exe the code was recompiled from (GOG 1.02). */
    static final String EXE_SHA256 = "2fa8d50c60398cc249c6d908de46b15f48e445dd0c605b5956e94fa2f445a713";   // AssassinsCreed_Dx9.exe, GOG 1.02
    static final String MARKER = ".import-ok";

    interface Progress { void update(String file, long done, long total, long bytesPerSecond); }

    static final class Result {
        final boolean ok; final String message; final int files; final long bytes;
        Result(boolean ok, String message, int files, long bytes) { this.ok = ok; this.message = message; this.files = files; this.bytes = bytes; }
    }

    private final ContentResolver cr;
    private final File dest;
    private final Progress progress;
    private volatile boolean cancelled;
    private long done, total, t0, lastUi;
    private final byte[] buf = new byte[1 << 20];

    GameImporter(ContentResolver cr, File dest, Progress progress) { this.cr = cr; this.dest = dest; this.progress = progress; }
    void cancel() { cancelled = true; }

    /** Is "rel" (forward slashes, relative to the game folder) something the game needs? */
    static boolean wanted(String rel) {
        String l = rel.toLowerCase(Locale.ROOT);
        if (l.contains("..")) return false;
        if (l.startsWith("resources/") || l.startsWith("videos/")) return !l.endsWith("/");
        if (l.contains("/")) return false;
        return l.equals("assassinscreed_dx9.exe") || l.equals("subtitles.json") || l.endsWith(".forge") || l.endsWith(".map") || l.endsWith(".dll");
    }

    static boolean installed(File dir) {
        return new File(dir, "AssassinsCreed_Dx9.exe").isFile() && new File(dir, "DataPC.forge").isFile();
    }

    static String sha256(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] b = new byte[1 << 16]; int n;
            while ((n = in.read(b)) > 0) md.update(b, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest()) sb.append(String.format(Locale.ROOT, "%02x", x));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
    }

    static long freeBytes(File dir) {
        dir.mkdirs();
        StatFs s = new StatFs(dir.getAbsolutePath());
        return s.getAvailableBytes();
    }

    // ------------------------------------------------------------------ folder (SAF tree)
    private static final class Doc { String id, rel; long size; }

    private List<Doc> list(Uri tree, String docId, String rel, int depth, List<Doc> out) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        try (Cursor c = cr.query(children, new String[] {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE }, null, null, null)) {
            if (c == null) return out;
            while (c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                String r = rel.isEmpty() ? name : rel + "/" + name;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    if (depth < 8) list(tree, id, r, depth + 1, out);
                } else {
                    Doc d = new Doc(); d.id = id; d.rel = r; d.size = c.isNull(3) ? 0 : c.getLong(3);
                    out.add(d);
                }
            }
        }
        return out;
    }

    /** The player picked a folder: the game folder itself, or a folder that contains it. */
    Result importTree(Uri tree) {
        try {
            String rootId = DocumentsContract.getTreeDocumentId(tree);
            List<Doc> all = list(tree, rootId, "", 0, new ArrayList<>());
            String prefix = findPrefix(all);
            if (prefix == null)
                return new Result(false, S.t(R.string.imp_no_exe_dir), 0, 0);
            List<Doc> files = new ArrayList<>();
            total = 0;
            for (Doc d : all) {
                if (!d.rel.startsWith(prefix)) continue;
                String rel = d.rel.substring(prefix.length());
                if (!wanted(rel)) continue;
                d.rel = rel; files.add(d); total += d.size;
            }
            // the exe first: a wrong game version stops the import before 6.5 GB are copied
            files.sort((a, b) -> Boolean.compare(!a.rel.equalsIgnoreCase("AssassinsCreed_Dx9.exe"), !b.rel.equalsIgnoreCase("AssassinsCreed_Dx9.exe")));
            long need = 0;
            for (Doc d : files) { File f = new File(dest, d.rel); if (!(f.isFile() && f.length() == d.size)) need += d.size; }
            if (need > freeBytes(dest) - (200L << 20))
                return new Result(false, S.f(R.string.imp_no_space, need / 1e9, freeBytes(dest) / 1e9), 0, 0);
            t0 = System.nanoTime(); done = 0;
            int n = 0;
            for (Doc d : files) {
                if (cancelled) return new Result(false, S.t(R.string.imp_cancelled), n, done);
                File out = new File(dest, d.rel);
                if (out.isFile() && out.length() == d.size) { done += d.size; tick(d.rel); n++; continue; }
                try (InputStream in = cr.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, d.id))) {
                    copy(in, out, d.rel);
                }
                n++;
                if (d.rel.equalsIgnoreCase("AssassinsCreed_Dx9.exe")) {
                    Result bad = checkExe();
                    if (bad != null) return bad;
                }
            }
            return finish(n);
        } catch (Exception e) {
            return new Result(false, S.f(R.string.imp_failed, e.getMessage()), 0, done);
        }
    }

    private static String findPrefix(List<Doc> all) {
        String best = null;
        for (Doc d : all) {
            String l = d.rel.toLowerCase(Locale.ROOT);
            if (l.equals("assassinscreed_dx9.exe") || l.endsWith("/assassinscreed_dx9.exe")) {
                String p = d.rel.substring(0, d.rel.length() - "AssassinsCreed_Dx9.exe".length());
                if (best == null || p.length() < best.length()) best = p;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ ZIP
    /** The player picked a ZIP of the game folder (possibly with a top folder inside). */
    Result importZip(Uri zip, long zipSize) {
        try {
            total = zipSize > 0 ? zipSize : 0;
            if (zipSize > freeBytes(dest) - (200L << 20))
                return new Result(false, S.f(R.string.imp_no_space, zipSize / 1e9, freeBytes(dest) / 1e9), 0, 0);
            t0 = System.nanoTime(); done = 0;
            int n = 0;
            try (InputStream raw = cr.openInputStream(zip);
                 ZipInputStream zin = new ZipInputStream(raw)) {
                String prefix = null;
                ZipEntry ze;
                while ((ze = zin.getNextEntry()) != null) {
                    if (cancelled) return new Result(false, S.t(R.string.imp_cancelled), n, done);
                    String name = ze.getName().replace('\\', '/');
                    if (ze.isDirectory() || name.contains("..")) continue;
                    if (prefix == null) {
                        String l = name.toLowerCase(Locale.ROOT);
                        if (l.equals("assassinscreed_dx9.exe") || l.endsWith("/assassinscreed_dx9.exe"))
                            prefix = name.substring(0, name.length() - "AssassinsCreed_Dx9.exe".length());
                    }
                    if (prefix == null) continue;
                    if (!name.startsWith(prefix)) continue;
                    String rel = name.substring(prefix.length());
                    if (!wanted(rel)) continue;
                    File out = new File(dest, rel);
                    copy(zin, out, rel);
                    n++;
                    if (rel.equalsIgnoreCase("AssassinsCreed_Dx9.exe")) {
                        Result bad = checkExe();
                        if (bad != null) return bad;
                    }
                }
            }
            if (n == 0) return new Result(false, S.t(R.string.imp_no_exe_dir), 0, 0);
            return finish(n);
        } catch (Exception e) {
            return new Result(false, S.f(R.string.imp_failed, e.getMessage()), 0, done);
        }
    }

    private Result checkExe() throws IOException {
        File exe = new File(dest, "AssassinsCreed_Dx9.exe");
        if (!exe.isFile()) return null;
        String got = sha256(exe);
        if (!EXE_SHA256.equalsIgnoreCase(got)) {
            return new Result(false, S.f(R.string.imp_bad_exe, EXE_SHA256.substring(0, 12), got.substring(0, 12)), 0, done);
        }
        return null;
    }

    private Result finish(int n) throws IOException {
        if (!installed(dest)) return new Result(false, S.t(R.string.imp_missing_data), n, done);
        new File(dest, MARKER).createNewFile();
        return new Result(true, S.f(R.string.imp_done, n, done / 1e9), n, done);
    }

    private void copy(InputStream in, File out, String label) throws IOException {
        File parent = out.getParentFile();
        if (parent != null) parent.mkdirs();
        try (OutputStream os = new FileOutputStream(out)) {
            int r;
            while ((r = in.read(buf)) > 0) {
                if (cancelled) throw new IOException("cancelled");
                os.write(buf, 0, r);
                done += r;
                tick(label);
            }
        }
    }

    private void tick(String label) {
        long now = System.nanoTime();
        if (now - lastUi < 100_000_000L) return;
        lastUi = now;
        double sec = (now - t0) / 1e9;
        long bps = sec > 0.05 ? (long) (done / sec) : 0;
        if (progress != null) progress.update(label, done, total, bps);
    }
}
