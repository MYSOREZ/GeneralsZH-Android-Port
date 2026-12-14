package com.generalsx.zerohour;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Logger;

/**
 * Content library for add-on packs (custom maps, control bar skins).
 *
 * Every imported pack lives in its own folder under {gameDir}/Packs/<Kind>/<id>/ :
 *   pack.json  - the pack's state file (what it contains, what it put into the game)
 *   files/     - the untouched imported content
 *   backup/    - anything that was moved aside to make room while the pack is live
 *
 * Switching a pack on copies its items into the game; switching it off removes exactly
 * what pack.json says was placed and puts back whatever was moved aside. Nothing outside
 * the recorded list is ever deleted.
 *
 * This class has no Android dependencies other than org.json.
 */
public final class PackManager {

    private static final Logger LOG = Logger.getLogger(PackManager.class.getName());

    public enum Kind { MAPS, CONTROLBAR }

    public enum Resolution { SKIP_CONFLICTS, REPLACE_EXISTING }

    public static final int MAP_SLOT_LIMIT = 200;

    private static final long MIN_FREE_BYTES = 64L << 20;
    private static final long MAX_IMPORT_BYTES = 6L << 30;
    private static final int MAX_IMPORT_FILES = 150_000;

    /* ------------------------------------------------------------------ model */

    public static final class FileRef {
        public final String src;   // path under files/
        public final String rel;   // path inside the item root ("" when the item is a single file)

        FileRef(String src, String rel) {
            this.src = src;
            this.rel = rel;
        }
    }

    public static final class Item {
        public String name;        // also the root name placed in the game folder
        public boolean fileRoot;   // true: root is one file; false: root is a folder
        public long bytes;
        public final List<FileRef> files = new ArrayList<>();
    }

    public static final class Planned {
        public String root;        // what we intend to create
        public String existing;    // actual name of something already there that we will move aside, or null
    }

    public static final class Pack {
        public String id;
        public String name;
        public Kind kind;
        public long importedAt;
        public long activatedAt;
        public long bytes;
        public String state = "idle";                  // idle | activating | active
        public final List<Item> items = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();
        public final List<String> placed = new ArrayList<>();
        public final List<String> backups = new ArrayList<>();
        public final List<Planned> planned = new ArrayList<>();

        public boolean isActive() { return "active".equals(state); }
        public int itemCount() { return items.size(); }
    }

    public static final class Conflict {
        public final String item;
        public final String type;    // "pack" (owned by another live pack) or "existing" (already in the game folder)
        public final String owner;   // pack name for type "pack", otherwise null

        Conflict(String item, String type, String owner) {
            this.item = item;
            this.type = type;
            this.owner = owner;
        }
    }

    public static final class Plan {
        public Pack pack;
        public final List<Item> clean = new ArrayList<>();
        public final List<Item> replaceable = new ArrayList<>();
        public final List<Item> blocked = new ArrayList<>();
        public final List<Conflict> conflicts = new ArrayList<>();
        public final List<String> willSwitchOff = new ArrayList<>();
        public int limit;          // 0 = no limit
        public int slotsUsed;      // slots taken by packs that stay live
        public int slotsIfSkip;
        public int slotsIfReplace;

        public boolean hasConflicts() { return !conflicts.isEmpty(); }

        public int slotsAfter(Resolution r) {
            return r == Resolution.REPLACE_EXISTING ? slotsIfReplace : slotsIfSkip;
        }

        public boolean fits(Resolution r) { return limit == 0 || slotsAfter(r) <= limit; }

        public int installCount(Resolution r) {
            return clean.size() + (r == Resolution.REPLACE_EXISTING ? replaceable.size() : 0);
        }
    }

    public interface Progress {
        boolean cancelled();
        void onProgress(String label, int done, int total);
    }

    public static final Progress NO_PROGRESS = new Progress() {
        @Override public boolean cancelled() { return false; }
        @Override public void onProgress(String label, int done, int total) { }
    };

    public static class CancelledException extends IOException {
        public CancelledException() { super("cancelled"); }
    }

    public static class EmptyPackException extends IOException {
        public EmptyPackException(String m) { super(m); }
    }

    public static class LimitException extends IOException {
        public final int needed;
        public final int limit;

        public LimitException(int needed, int limit) {
            super("slot limit exceeded: " + needed + " > " + limit);
            this.needed = needed;
            this.limit = limit;
        }
    }

    /* ----------------------------------------------------------------- set-up */

    private final Kind kind;
    private final File root;     // {gameDir}/Packs/<Kind>
    private final File target;   // where live items are placed

    public PackManager(Kind kind, File gameDir, File targetDir) {
        this.kind = kind;
        this.root = new File(gameDir, "Packs" + File.separator + (kind == Kind.MAPS ? "Maps" : "ControlBar"));
        this.target = targetDir;
    }

    public static PackManager forMaps(File gameDir) {
        return new PackManager(
            Kind.MAPS,
            gameDir,
            new File(DataPackInstaller.userDataDir(), "Maps")
        );
    }

    public static PackManager forControlBar(File gameDir) {
        return new PackManager(Kind.CONTROLBAR, gameDir, gameDir);
    }

    public Kind kind() { return kind; }
    public File storeDir() { return root; }
    public File targetDir() { return target; }
    public boolean exclusive() { return kind == Kind.CONTROLBAR; }
    public int slotLimit() { return kind == Kind.MAPS ? MAP_SLOT_LIMIT : 0; }

    private static boolean isSafePackId(String id) {
        return id != null && id.matches("[a-z0-9][a-z0-9-]{0,63}");
    }

    private File packDir(String id) { return new File(root, id); }
    private File filesDir(String id) { return new File(packDir(id), "files"); }
    private File backupDir(String id) { return new File(packDir(id), "backup"); }

    /* ---------------------------------------------------------------- listing */

    /** Loads all packs, newest first. Finishes or undoes anything an earlier crash left half-done. */
    public synchronized List<Pack> list() {
        List<Pack> out = new ArrayList<>();
        File[] dirs = root.listFiles();
        if (dirs == null) {
            // A missing library directory is a normal first-run state; an existing
            // but unreadable path is not an empty library and must be reported.
            if (!root.exists()) return out;
            throw new IllegalStateException("Cannot read pack library: " + root.getAbsolutePath());
        }
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            if (d.getName().startsWith(".incoming-")) {
                deleteRecursive(d);
                continue;
            }
            File manifest = new File(d, "pack.json");
            if (!manifest.isFile()) continue;
            try {
                Pack p = readPack(manifest, kind);
                if ("activating".equals(p.state)) {
                    // Finish recovery before publishing the pack as idle. The
                    // manifest may have been left in "activating" by a process
                    // death at any point in the install loop.
                    rollbackPlanned(p);
                    deleteTreeChecked(backupDir(p.id));
                    p.state = "idle";
                    p.placed.clear();
                    p.backups.clear();
                    p.planned.clear();
                    p.activatedAt = 0;
                    save(p);
                }
                out.add(p);
            } catch (Exception error) {
                // Keep healthy packs visible, but leave a diagnostic for damaged entries.
                LOG.warning("Skipping unreadable pack manifest " + manifest + ": " + error);
            }
        }
        Collections.sort(out, new Comparator<Pack>() {
            @Override public int compare(Pack a, Pack b) { return Long.compare(b.importedAt, a.importedAt); }
        });
        return out;
    }

    public synchronized Pack find(String id) {
        if (!isSafePackId(id)) return null;
        File manifest = new File(packDir(id), "pack.json");
        if (!manifest.isFile()) return null;
        try {
            return readPack(manifest, kind);
        } catch (Exception e) {
            return null;
        }
    }

    /** Distinct map slots used by live packs. */
    public synchronized int slotsUsed(List<Pack> packs) {
        Set<String> names = new HashSet<>();
        for (Pack p : packs) {
            if (p.isActive()) for (String r : p.placed) names.add(r.toLowerCase(Locale.ROOT));
        }
        return names.size();
    }

    /* ----------------------------------------------------------------- import */

    public final class ImportSession {
        private final File dir;
        private final File files;
        private final String canonicalFiles;
        private final String displayName;
        private long bytes;
        private int count;
        private boolean closed;
        private final Set<String> importedPaths = new HashSet<>();

        private ImportSession(File dir, String displayName) throws IOException {
            this.dir = dir;
            this.files = new File(dir, "files");
            this.displayName = displayName;
            if (!files.mkdirs() && !files.isDirectory()) throw new IOException("cannot create " + files);
            this.canonicalFiles = files.getCanonicalPath();
        }

        public long bytes() { return bytes; }
        public int count() { return count; }

        /** Stores one file. The stream is read to its end but not closed. Unsafe or junk paths are ignored. */
        public void addFile(String rawPath, InputStream in) throws IOException {
            if (in == null) throw new IOException("cannot read imported file: " + rawPath);
            String rel = cleanRel(rawPath);
            if (rel == null) return;
            // Stored skins must not look like live archives: the engine may scan the game folder
            // (subfolders included) for *.big, and every stored skin would then load at once.
            if (kind == Kind.CONTROLBAR && rel.toLowerCase(Locale.ROOT).endsWith(".big")) rel = rel + ".keep";
            if (count >= MAX_IMPORT_FILES) throw new IOException("too many files");
            File out = new File(files, rel);
            String canon = out.getCanonicalPath();
            if (!canon.startsWith(canonicalFiles + File.separator)) {
                throw new IOException("import path escapes storage: " + rawPath);
            }
            String key = rel.toLowerCase(Locale.ROOT);
            if (!importedPaths.add(key) || out.exists()) {
                throw new IOException("duplicate file path: " + rel);
            }
            File parent = out.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                importedPaths.remove(key);
                throw new IOException("cannot create " + parent);
            }
            if (files.getUsableSpace() < MIN_FREE_BYTES) {
                importedPaths.remove(key);
                throw new IOException("not enough free space");
            }
            long fileBytes = 0;
            try (OutputStream os = new FileOutputStream(out)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while (true) {
                    n = in.read(buf);
                    if (n < 0) break;
                    if (n == 0) {
                        // Some document providers return zero from a bulk read.
                        // Fall back to a single-byte read so the import cannot
                        // spin forever without making progress.
                        int one = in.read();
                        if (one < 0) break;
                        if (bytes + fileBytes + 1 > MAX_IMPORT_BYTES) {
                            throw new IOException("import too large");
                        }
                        os.write(one);
                        fileBytes++;
                        continue;
                    }
                    if (bytes + fileBytes + n > MAX_IMPORT_BYTES) {
                        throw new IOException("import too large");
                    }
                    os.write(buf, 0, n);
                    fileBytes += n;
                }
            } catch (IOException | RuntimeException error) {
                deleteRecursive(out);
                importedPaths.remove(key);
                throw error;
            }
            bytes += fileBytes;
            count++;
        }

        /** Scans what was stored and turns it into a pack. */
        public Pack commit() throws IOException {
            if (closed) throw new IllegalStateException();
            closed = true;
            Pack p = new Pack();
            p.kind = kind;
            p.name = displayName;
            p.importedAt = System.currentTimeMillis();
            if (kind == Kind.MAPS) scanMaps(files, p); else scanBig(files, p);
            for (Item item : p.items) validateRootName(item.name, kind);
            if (p.items.isEmpty()) {
                deleteRecursive(dir);
                throw new EmptyPackException(kind == Kind.MAPS ? "no maps" : "no archives");
            }
            long total = 0;
            for (Item it : p.items) total += it.bytes;
            p.bytes = total;
            p.id = freshId(displayName);
            save(p, dir);
            File dest = packDir(p.id);
            if (!dir.renameTo(dest)) {
                deleteRecursive(dir);
                throw new IOException("cannot finalise import");
            }
            return p;
        }

        public void abort() {
            closed = true;
            deleteRecursive(dir);
        }
    }

    public synchronized ImportSession beginImport(String displayName) throws IOException {
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("cannot create " + root);
        File dir = null;
        for (int attempt = 0; attempt < 32; attempt++) {
            String suffix = Long.toString(System.nanoTime(), 36) + "-" + attempt;
            File candidate = new File(root, ".incoming-" + suffix);
            if (candidate.mkdir()) {
                dir = candidate;
                break;
            }
            if (candidate.exists()) continue;
            throw new IOException("cannot create import session: " + candidate);
        }
        if (dir == null) throw new IOException("cannot allocate a unique import session");
        try {
            String name = displayName == null || displayName.trim().isEmpty()
                    ? "Imported pack" : displayName.trim();
            return new ImportSession(dir, name);
        } catch (IOException | RuntimeException error) {
            deleteRecursive(dir);
            throw error;
        }
    }

    private String freshId(String name) {
        String base = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (base.isEmpty()) base = "pack";
        if (base.length() > 32) base = base.substring(0, 32);
        String id = base + "-" + Long.toString(System.currentTimeMillis(), 36);
        int n = 1;
        while (packDir(id).exists()) id = base + "-" + Long.toString(System.currentTimeMillis(), 36) + (n++);
        return id;
    }

    static String cleanRel(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        // Archive entry names must be relative; do not flatten absolute paths.
        if (raw.startsWith("/") || raw.startsWith("\\")
                || raw.matches("^[A-Za-z]:.*")) return null;
        String[] parts = raw.replace('\\', '/').split("/");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) return null;
            if (part.equals("__MACOSX") || part.startsWith("._")) return null;
            if (part.indexOf('\0') >= 0) return null;
            if (sb.length() > 0) sb.append('/');
            sb.append(part);
        }
        if (sb.length() == 0) return null;
        String last = parts[parts.length - 1].toLowerCase(Locale.ROOT);
        if (last.equals(".ds_store") || last.equals("thumbs.db") || last.equals("desktop.ini")) return null;
        return sb.toString();
    }

    /* ---------------------------------------------------------------- scanning */

    private static final int MAX_SCAN_DEPTH = 64;
    private static final int MAX_SCAN_ENTRIES = 200_000;
    private static final long MAX_MAP_SCAN_WORK = 5_000_000L;

    private static void countMapScanWork(long[] work) throws IOException {
        if (++work[0] > MAX_MAP_SCAN_WORK) {
            throw new IOException("map pack layout is too complex to scan safely");
        }
    }

    private static void walk(File base, String rel, List<String> out,
                             int depth, int[] entryCounter) throws IOException {
        if (depth > MAX_SCAN_DEPTH) {
            throw new IOException("imported content is nested too deeply");
        }
        File dir = rel.isEmpty() ? base : new File(base, rel);
        File[] kids = dir.listFiles();
        if (kids == null) {
            throw new IOException("cannot enumerate imported content directory: " + dir);
        }
        Arrays.sort(kids);
        for (File k : kids) {
            if (++entryCounter[0] > MAX_SCAN_ENTRIES) {
                throw new IOException("imported content contains too many entries");
            }
            String r = rel.isEmpty() ? k.getName() : rel + "/" + k.getName();
            // Imported payloads are ordinary files and directories. Never follow
            // symbolic links while scanning: a modified pack could otherwise make
            // the scan escape its files/ tree or recurse through a link cycle.
            if (Files.isSymbolicLink(k.toPath())) {
                throw new IOException("symbolic links are not allowed in imported content: " + k);
            }
            if (k.isDirectory()) walk(base, r, out, depth + 1, entryCounter);
            else if (k.isFile()) out.add(r);
            else throw new IOException("unsupported imported filesystem entry: " + k);
        }
    }

    private static String parentOf(String rel) {
        int i = rel.lastIndexOf('/');
        return i < 0 ? "" : rel.substring(0, i);
    }

    private static String nameOf(String rel) {
        return rel.substring(rel.lastIndexOf('/') + 1);
    }

    private static boolean isUnder(String file, String dir) {
        return dir.isEmpty() || file.startsWith(dir + "/");
    }

    static void scanMaps(File filesDir, Pack p) throws IOException {
        List<String> all = new ArrayList<>();
        walk(filesDir, "", all, 0, new int[]{0});
        long[] scanWork = {0};
        Map<String, List<String>> mapsByDir = new TreeMap<>();
        for (String f : all) {
            countMapScanWork(scanWork);
            if (f.toLowerCase(Locale.ROOT).endsWith(".map")) {
                List<String> l = mapsByDir.get(parentOf(f));
                if (l == null) { l = new ArrayList<>(); mapsByDir.put(parentOf(f), l); }
                l.add(f);
            }
        }
        Set<String> seen = new HashSet<>();
        for (Map.Entry<String, List<String>> e : mapsByDir.entrySet()) {
            String dir = e.getKey();
            List<String> maps = e.getValue();
            for (String m : maps) {
                String nm = nameOf(m);
                String base = nm.substring(0, nm.length() - 4);
                if (base.isEmpty() || base.equals(".") || base.equals("..")) continue;
                Item it = new Item();
                it.name = base;
                it.fileRoot = false;
                if (maps.size() == 1) {
                    for (String f : all) {
                        countMapScanWork(scanWork);
                        if (!isUnder(f, dir)) continue;
                        boolean nested = false;
                        for (String other : mapsByDir.keySet()) {
                            countMapScanWork(scanWork);
                            if (!other.isEmpty() && !other.equals(dir) && isUnder(other, dir) && isUnder(f, other)) { nested = true; break; }
                        }
                        if (nested) continue;
                        it.files.add(new FileRef(f, dir.isEmpty() ? f : f.substring(dir.length() + 1)));
                    }
                } else {
                    String prefix = base.toLowerCase(Locale.ROOT) + ".";
                    for (String f : all) {
                        countMapScanWork(scanWork);
                        if (parentOf(f).equals(dir) && nameOf(f).toLowerCase(Locale.ROOT).startsWith(prefix)) {
                            it.files.add(new FileRef(f, nameOf(f)));
                        }
                    }
                }
                if (!seen.add(base.toLowerCase(Locale.ROOT))) {
                    p.warnings.add("duplicate:" + base);
                    continue;
                }
                for (FileRef fr : it.files) it.bytes += new File(filesDir, fr.src).length();
                p.items.add(it);
            }
        }
    }

    static void scanBig(File filesDir, Pack p) throws IOException {
        List<String> all = new ArrayList<>();
        walk(filesDir, "", all, 0, new int[]{0});
        Set<String> seen = new HashSet<>();
        for (String f : all) {
            String stored = nameOf(f);
            if (!stored.toLowerCase(Locale.ROOT).endsWith(".big.keep")) continue;
            String nm = stored.substring(0, stored.length() - 5);
            if (!seen.add(nm.toLowerCase(Locale.ROOT))) {
                p.warnings.add("duplicate:" + nm);
                continue;
            }
            Item it = new Item();
            it.name = nm;
            it.fileRoot = true;
            it.files.add(new FileRef(f, ""));
            it.bytes = new File(filesDir, f).length();
            p.items.add(it);
        }
    }

    /* ---------------------------------------------------------------- planning */

    private Map<String, String> targetNames() {
        Map<String, String> m = new HashMap<>();
        File[] kids = target.listFiles();
        if (kids == null) {
            if (!target.exists()) return m;
            throw new IllegalStateException("Cannot read pack target directory: " + target.getAbsolutePath());
        }
        for (File k : kids) m.put(k.getName().toLowerCase(Locale.ROOT), k.getName());
        return m;
    }

    /** Works out what switching a pack on would do, without touching anything. */
    public synchronized Plan plan(Pack pack) {
        Plan pl = new Plan();
        pl.pack = pack;
        pl.limit = slotLimit();

        List<Pack> all = list();
        Map<String, String> ownerOfRoot = new HashMap<>();       // lower root -> pack name
        Set<String> restoredByOthers = new HashSet<>();           // lower names a switched-off pack will give back
        Set<String> freedRoots = new HashSet<>();                 // lower roots a switched-off pack will remove
        Set<String> liveSlots = new HashSet<>();

        for (Pack other : all) {
            if (!other.isActive() || other.id.equals(pack.id)) continue;
            if (exclusive()) {
                pl.willSwitchOff.add(other.name);
                for (String r : other.placed) freedRoots.add(r.toLowerCase(Locale.ROOT));
                for (String b : other.backups) restoredByOthers.add(b.toLowerCase(Locale.ROOT));
            } else {
                for (String r : other.placed) {
                    String k = r.toLowerCase(Locale.ROOT);
                    ownerOfRoot.put(k, other.name);
                    liveSlots.add(k);
                }
            }
        }
        pl.slotsUsed = liveSlots.size();

        Map<String, String> present = targetNames();
        for (Item it : pack.items) {
            String k = it.name.toLowerCase(Locale.ROOT);
            if (ownerOfRoot.containsKey(k)) {
                pl.blocked.add(it);
                pl.conflicts.add(new Conflict(it.name, "pack", ownerOfRoot.get(k)));
                continue;
            }
            boolean exists = present.containsKey(k);
            if (exists && freedRoots.contains(k) && !restoredByOthers.contains(k)) exists = false;
            if (!exists && restoredByOthers.contains(k)) exists = true;
            if (exists) {
                pl.replaceable.add(it);
                pl.conflicts.add(new Conflict(it.name, "existing", null));
            } else {
                pl.clean.add(it);
            }
        }

        Set<String> afterSkip = new HashSet<>(liveSlots);
        for (Item it : pl.clean) afterSkip.add(it.name.toLowerCase(Locale.ROOT));
        pl.slotsIfSkip = afterSkip.size();
        Set<String> afterReplace = new HashSet<>(afterSkip);
        for (Item it : pl.replaceable) afterReplace.add(it.name.toLowerCase(Locale.ROOT));
        pl.slotsIfReplace = afterReplace.size();
        return pl;
    }

    /* -------------------------------------------------------------- switch on */

    public synchronized void activate(String packId, Resolution res, Progress prog) throws IOException {
        if (prog == null) prog = NO_PROGRESS;
        Pack p = find(packId);
        if (p == null) throw new IOException("pack not found");
        if (!"idle".equals(p.state)) throw new IOException("pack is not idle");

        Plan pl = plan(p);
        List<Item> chosen = new ArrayList<>(pl.clean);
        if (res == Resolution.REPLACE_EXISTING) chosen.addAll(pl.replaceable);
        if (chosen.isEmpty()) throw new EmptyPackException("nothing to install");
        if (!pl.fits(res)) throw new LimitException(pl.slotsAfter(res), pl.limit);

        // Validate every selected payload before switching off any currently
        // active exclusive pack. A damaged/missing imported file must not leave
        // the user's current control-bar pack disabled.
        validateActivationSources(p, chosen);

        if (exclusive()) {
            List<Pack> activePacks = new ArrayList<>();
            for (Pack other : list()) {
                if (other.isActive() && !other.id.equals(p.id)) activePacks.add(other);
            }
            // Validate every pack that will be switched off before changing the
            // first one. This catches missing/orphaned recovery data early.
            validateExclusiveDeactivationSources(activePacks);
            for (Pack other : activePacks) deactivateLocked(other, prog);
        }

        Map<String, String> present = targetNames();
        List<Planned> planned = new ArrayList<>();
        List<Item> toCopy = new ArrayList<>();
        for (Item it : chosen) {
            String existing = present.get(it.name.toLowerCase(Locale.ROOT));
            if (existing != null && res != Resolution.REPLACE_EXISTING) continue;
            Planned pn = new Planned();
            pn.root = it.name;
            pn.existing = existing;
            planned.add(pn);
            toCopy.add(it);
        }
        if (toCopy.isEmpty()) throw new EmptyPackException("nothing to install");

        if (!target.isDirectory() && !target.mkdirs()) throw new IOException("cannot create " + target);

        p.state = "activating";
        p.planned.clear();
        p.planned.addAll(planned);
        save(p);

        int total = 0;
        for (Item it : toCopy) total += it.files.size();
        int done = 0;
        File store = filesDir(p.id);
        try {
            for (int i = 0; i < toCopy.size(); i++) {
                Item it = toCopy.get(i);
                Planned pn = planned.get(i);
                if (pn.existing != null) {
                    moveAside(pn.existing, p.id);
                    p.backups.add(pn.existing);
                }
                for (FileRef fr : it.files) {
                    if (prog.cancelled()) throw new CancelledException();
                    File dst = it.fileRoot ? new File(target, it.name) : new File(target, it.name + File.separator + fr.rel.replace('/', File.separatorChar));
                    copyFile(new File(store, fr.src), dst);
                    prog.onProgress(it.name, ++done, total);
                }
                p.placed.add(it.name);
            }
        } catch (IOException | RuntimeException e) {
            try {
                rollbackPlanned(p);
                p.state = "idle";
                p.placed.clear();
                p.backups.clear();
                p.planned.clear();
                save(p);
            } catch (IOException rollbackError) {
                // Keep the activating state and recovery plan on disk so a later
                // library scan can retry without discarding the only backup.
                rollbackError.addSuppressed(e);
                throw rollbackError;
            }
            throw e;
        }
        p.state = "active";
        p.activatedAt = System.currentTimeMillis();
        p.planned.clear();
        save(p);
    }

    /**
     * Read-only preflight for an exclusive switch. Every live root must still
     * exist, or have its original backup available for a retry-safe restore.
     * Backup directories may not contain unreferenced entries.
     */
    private void validateExclusiveDeactivationSources(List<Pack> packs) throws IOException {
        for (Pack pack : packs) {
            Set<String> placed = new HashSet<>();
            for (String rootName : pack.placed) placed.add(rootName.toLowerCase(Locale.ROOT));
            Set<String> backups = new HashSet<>();
            for (String backupName : pack.backups) {
                String key = backupName.toLowerCase(Locale.ROOT);
                if (!placed.contains(key) || !backups.add(key)) {
                    throw new IOException("inconsistent backup manifest for pack: " + pack.id);
                }
            }

            File backupRoot = backupDir(pack.id);
            if (backupRoot.exists()) {
                if (!backupRoot.isDirectory()) throw new IOException("backup path is not a directory: " + backupRoot);
                File[] entries = backupRoot.listFiles();
                if (entries == null) throw new IOException("cannot inspect backups: " + backupRoot);
                for (File entry : entries) {
                    if (!backups.contains(entry.getName().toLowerCase(Locale.ROOT))) {
                        throw new IOException("unreferenced recovery backup: " + entry);
                    }
                }
            }

            for (String rootName : pack.placed) {
                File live = new File(target, rootName);
                File saved = backups.contains(rootName.toLowerCase(Locale.ROOT))
                        ? new File(backupRoot, findBackupName(pack, rootName)) : null;
                if (saved == null) {
                    if (!live.exists()) throw new IOException("active pack entry is missing: " + live);
                } else if (!saved.exists() && !live.exists()) {
                    throw new IOException("missing both live entry and original backup: " + live);
                }
            }
        }
    }

    private static String findBackupName(Pack pack, String rootName) {
        for (String backup : pack.backups) {
            if (backup.equalsIgnoreCase(rootName)) return backup;
        }
        return rootName;
    }

    /**
     * Performs a read-only preflight of selected pack payloads. This deliberately
     * runs before exclusive packs are deactivated, so missing or unreadable import
     * files fail without changing the currently installed control bar.
     */
    private void validateActivationSources(Pack p, List<Item> chosen) throws IOException {
        File store = filesDir(p.id);
        String canonicalStore = store.getCanonicalPath();
        for (Item item : chosen) {
            for (FileRef ref : item.files) {
                File source = new File(store, ref.src);
                String canonicalSource = source.getCanonicalPath();
                if (!canonicalSource.startsWith(canonicalStore + File.separator)
                        || !source.isFile() || !source.canRead()) {
                    throw new IOException("pack payload is missing or unreadable: " + ref.src);
                }
            }
        }
        if (target.exists()) {
            if (!target.isDirectory() || !target.canWrite()) {
                throw new IOException("pack target is not a writable directory: " + target);
            }
        } else {
            File parent = target.getParentFile();
            if (parent == null || (!parent.isDirectory() && !parent.mkdirs()) || !parent.canWrite()) {
                throw new IOException("pack target parent is not writable: " + parent);
            }
        }
    }

    /* ------------------------------------------------------------- switch off */

    public synchronized void deactivate(String packId) throws IOException {
        Pack p = find(packId);
        if (p == null) return;
        deactivateLocked(p, NO_PROGRESS);
    }

    private void deactivateLocked(Pack p, Progress prog) throws IOException {
        if ("activating".equals(p.state)) {
            rollbackPlanned(p);
        } else if (p.isActive()) {
            int total = p.placed.size(), done = 0;
            for (String r : p.placed) {
                String original = null;
                for (String backup : p.backups) {
                    if (backup.equalsIgnoreCase(r)) {
                        original = backup;
                        break;
                    }
                }
                if (original != null) {
                    File saved = new File(backupDir(p.id), original);
                    File destination = new File(target, original);
                    if (saved.exists()) {
                        // Replace the modded entry only while its original backup
                        // is still present. Once restored, a retry must not delete it.
                        deleteTreeChecked(destination);
                        moveTree(saved, destination);
                        if (saved.exists() || !destination.exists()) {
                            throw new IOException("could not verify restoration of " + destination);
                        }
                    } else if (!destination.exists()) {
                        throw new IOException("missing both backup and restored entry: " + destination);
                    }
                    // No backup means this original was already restored by an
                    // earlier attempt; leave it untouched on retry.
                } else {
                    // This root had no original content before activation.
                    deleteTreeChecked(new File(target, r));
                }
                prog.onProgress(r, ++done, total);
            }
        }
        deleteTreeChecked(backupDir(p.id));
        p.state = "idle";
        p.placed.clear();
        p.backups.clear();
        p.planned.clear();
        p.activatedAt = 0;
        save(p);
    }

    public synchronized void delete(String packId) throws IOException {
        if (!isSafePackId(packId)) throw new IOException("invalid pack id");
        Pack p = find(packId);
        if (p == null) {
            File dir = packDir(packId);
            if (dir.exists()) {
                throw new IOException("cannot safely delete pack with a missing or invalid manifest: " + dir);
            }
            return;
        }
        if (!"idle".equals(p.state)) {
            deactivateLocked(p, NO_PROGRESS);
        }

        // An idle manifest should never own recovery backups. If any remain,
        // preserve them rather than silently deleting the only possible copy
        // of original game data.
        File backups = backupDir(packId);
        if (backups.exists()) {
            if (!backups.isDirectory()) {
                throw new IOException("backup path is not a directory: " + backups);
            }
            File[] remaining = backups.listFiles();
            if (remaining == null) {
                throw new IOException("cannot inspect pack backups: " + backups);
            }
            if (remaining.length != 0) {
                throw new IOException("refusing to delete pack with unreconciled backups: " + backups);
            }
            deleteTreeChecked(backups);
        }

        // Checked deletion ensures a failed filesystem operation is reported
        // instead of leaving a partially deleted pack that looks successful.
        deleteTreeChecked(packDir(packId));
    }

    /* ----------------------------------------------------------- file helpers */

    private void moveAside(String actualName, String packId) throws IOException {
        File src = new File(target, actualName);
        File dst = new File(backupDir(packId), actualName);
        File parent = dst.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("cannot create " + parent);
        if (dst.exists()) throw new IOException("backup destination already exists: " + dst);
        moveTree(src, dst);
    }

    private void restoreAside(String actualName, String packId) throws IOException {
        File src = new File(backupDir(packId), actualName);
        File dst = new File(target, actualName);
        if (!src.exists()) {
            if (dst.exists()) return; // A prior recovery already restored this entry.
            throw new IOException("missing pack backup: " + src);
        }
        if (dst.exists()) deleteTreeChecked(dst);
        moveTree(src, dst);
    }

    private static void moveTree(File src, File dst) throws IOException {
        if (src.renameTo(dst)) return;
        copyTree(src, dst);
        deleteTreeChecked(src);
    }

    private static void copyTree(File src, File dst) throws IOException {
        if (src.isDirectory()) {
            if (!dst.isDirectory() && !dst.mkdirs()) throw new IOException("cannot create " + dst);
            File[] kids = src.listFiles();
            if (kids == null) throw new IOException("cannot read " + src);
            for (File k : kids) copyTree(k, new File(dst, k.getName()));
        } else {
            copyFile(src, dst);
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("cannot create " + parent);
        File part = new File(dst.getPath() + ".part");
        try (InputStream in = new BufferedInputStream(new FileInputStream(src), 64 * 1024);
             FileOutputStream out = new FileOutputStream(part)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            // Do not publish the staged file until its contents have been
            // pushed to stable storage as far as the filesystem supports.
            out.flush();
            out.getFD().sync();
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw e;
        }
        // Catch short writes before touching an existing destination or
        // allowing moveTree() to remove the source backup.
        if (part.length() != src.length()) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("incomplete copy: " + src);
        }
        try {
            // Replace the destination directly from the staged file. Do not delete
            // the old destination first: if the final rename fails, it must remain.
            Files.move(part.toPath(), dst.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            // Compatibility fallback for filesystems without atomic replacement.
            Files.move(part.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException error) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw error;
        }
    }

    /** Undoes an interrupted or cancelled activation using only what was recorded before it began. */
    private void rollbackPlanned(Pack p) throws IOException {
        for (int i = p.planned.size() - 1; i >= 0; i--) {
            Planned pn = p.planned.get(i);
            File dst = new File(target, pn.root);
            File part = new File(dst.getPath() + ".part");
            if (part.exists()) deleteTreeChecked(part);
            if (pn.existing == null) {
                deleteTreeChecked(dst);
            } else {
                File saved = new File(backupDir(p.id), pn.existing);
                File orig = new File(target, pn.existing);
                if (saved.exists()) {
                    deleteTreeChecked(dst);
                    if (orig.exists()) throw new IOException("cannot restore original; destination is occupied: " + orig);
                    moveTree(saved, orig);
                    if (saved.exists() || !orig.exists()) {
                        throw new IOException("could not verify restoration of " + orig);
                    }
                } else {
                    // A missing backup is acceptable only after the original has
                    // been restored and the newly installed root is gone. Compare
                    // canonical paths because Android storage is normally
                    // case-sensitive, while some supported filesystems are not.
                    boolean samePath = dst.getCanonicalFile().equals(orig.getCanonicalFile());
                    if (!orig.exists() || (!samePath && dst.exists())) {
                        throw new IOException("recovery backup is missing or installed content remains: " + orig);
                    }
                }
            }
        }
    }

    /** Deletes a tree only when every entry can be enumerated and removed. */
    private static void deleteTreeChecked(File f) throws IOException {
        if (f == null || !f.exists()) return;
        if (f.isDirectory() && !Files.isSymbolicLink(f.toPath())) {
            File[] kids = f.listFiles();
            if (kids == null) throw new IOException("cannot read directory " + f);
            for (File k : kids) deleteTreeChecked(k);
        }
        Files.deleteIfExists(f.toPath());
    }

    static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory() && !Files.isSymbolicLink(f.toPath())) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    /* ------------------------------------------------------------ persistence */

    private void save(Pack p) throws IOException { save(p, packDir(p.id)); }

    private static void save(Pack p, File dir) throws IOException {
        JSONObject o = new JSONObject();
        try {
            o.put("schema", 1);
            o.put("id", p.id);
            o.put("name", p.name);
            o.put("kind", p.kind.name());
            o.put("importedAt", p.importedAt);
            o.put("activatedAt", p.activatedAt);
            o.put("bytes", p.bytes);
            o.put("state", p.state);
            JSONArray items = new JSONArray();
            for (Item it : p.items) {
                JSONObject jo = new JSONObject();
                jo.put("name", it.name);
                jo.put("fileRoot", it.fileRoot);
                jo.put("bytes", it.bytes);
                JSONArray fl = new JSONArray();
                for (FileRef fr : it.files) {
                    JSONArray pair = new JSONArray();
                    pair.put(fr.src);
                    pair.put(fr.rel);
                    fl.put(pair);
                }
                jo.put("files", fl);
                items.put(jo);
            }
            o.put("items", items);
            o.put("warnings", toArray(p.warnings));
            o.put("placed", toArray(p.placed));
            o.put("backups", toArray(p.backups));
            JSONArray pl = new JSONArray();
            for (Planned pn : p.planned) {
                JSONObject jo = new JSONObject();
                jo.put("root", pn.root);
                jo.put("existing", pn.existing == null ? "" : pn.existing);
                pl.put(jo);
            }
            o.put("planned", pl);
        } catch (org.json.JSONException e) {
            throw new IOException(e);
        }
        File tmp = new File(dir, "pack.json.tmp");
        File destination = new File(dir, "pack.json");
        try (FileOutputStream os = new FileOutputStream(tmp)) {
            os.write(o.toString().getBytes(StandardCharsets.UTF_8));
            os.flush();
            os.getFD().sync();
        }
        try {
            Files.move(tmp.toPath(), destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            // Some document-backed or unusual filesystems do not support atomic
            // rename. Keep the replacement path as a compatibility fallback.
            Files.move(tmp.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static JSONArray toArray(List<String> l) {
        JSONArray a = new JSONArray();
        for (String s : l) a.put(s);
        return a;
    }

    private static List<String> readStrings(JSONArray a, List<String> into) throws org.json.JSONException {
        if (a != null) for (int i = 0; i < a.length(); i++) into.add(a.getString(i));
        return into;
    }

    private static boolean safeStoredPath(String path, boolean allowEmpty) {
        if (path == null || path.indexOf(0) >= 0 || path.indexOf((char) 92) >= 0
                || path.startsWith("/") || path.matches("^[A-Za-z]:.*")) return false;
        if (path.isEmpty()) return allowEmpty;
        String[] parts = path.split("/", -1);
        for (String part : parts) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        }
        return true;
    }

    static boolean isSafePackRootName(String name, Kind packKind) {
        if (!safeStoredPath(name, false) || name.indexOf('/') >= 0
                || name.equalsIgnoreCase("pack.json") || name.equalsIgnoreCase("files")
                || name.equalsIgnoreCase("backup")) return false;
        // Control-bar packs are stored below gameDir/Packs/ControlBar while
        // their live target is gameDir itself. Replacing the Packs directory
        // would move the library containing the pack and its recovery backups.
        return packKind != Kind.CONTROLBAR || !name.equalsIgnoreCase("Packs");
    }

    private static void validateRootName(String name, Kind packKind) throws IOException {
        if (!isSafePackRootName(name, packKind)) {
            throw new IOException("unsafe pack root name");
        }
    }

    private static Pack readPack(File manifest, Kind expectedKind) throws IOException, org.json.JSONException {
        if (manifest.length() <= 0 || manifest.length() > (8L << 20)) {
            throw new IOException("invalid pack manifest size: " + manifest);
        }
        byte[] data = Files.readAllBytes(manifest.toPath());
        JSONObject o = new JSONObject(new String(data, StandardCharsets.UTF_8));
        Pack p = new Pack();
        p.id = o.getString("id");
        if (!isSafePackId(p.id) || !p.id.equals(manifest.getParentFile().getName())) {
            throw new IOException("invalid pack id or directory mismatch");
        }
        p.name = o.getString("name");
        p.kind = Kind.valueOf(o.getString("kind"));
        if (p.kind != expectedKind) throw new IOException("pack kind does not match library");
        if (p.name.trim().isEmpty()) throw new IOException("empty pack name");
        p.importedAt = o.optLong("importedAt");
        p.activatedAt = o.optLong("activatedAt");
        p.bytes = o.optLong("bytes");
        p.state = o.optString("state", "idle");
        JSONArray items = o.optJSONArray("items");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject jo = items.getJSONObject(i);
                Item it = new Item();
                it.name = jo.getString("name");
                validateRootName(it.name, expectedKind);
                String itemKey = it.name.toLowerCase(Locale.ROOT);
                for (Item prior : p.items) {
                    if (prior.name.toLowerCase(Locale.ROOT).equals(itemKey)) throw new IOException("duplicate pack item root");
                }
                it.fileRoot = jo.optBoolean("fileRoot");
                it.bytes = jo.optLong("bytes");
                if (it.bytes < 0) throw new IOException("negative item size");
                JSONArray fl = jo.optJSONArray("files");
                if (fl == null || fl.length() == 0) throw new IOException("pack item has no files");
                File filesRoot = new File(manifest.getParentFile(), "files");
                String canonicalFiles = filesRoot.getCanonicalPath() + File.separator;
                for (int k = 0; k < fl.length(); k++) {
                    JSONArray pair = fl.getJSONArray(k);
                    String src = pair.getString(0);
                    String rel = pair.getString(1);
                    if (!safeStoredPath(src, false) || !safeStoredPath(rel, true)) {
                        throw new IOException("unsafe stored pack path");
                    }
                    File source = new File(filesRoot, src);
                    if (!source.getCanonicalPath().startsWith(canonicalFiles) || !source.isFile()) {
                        throw new IOException("missing or escaped stored pack file");
                    }
                    if (it.fileRoot && !rel.isEmpty()) throw new IOException("invalid file-root item");
                    it.files.add(new FileRef(src, rel));
                }
                p.items.add(it);
            }
        }
        readStrings(o.optJSONArray("warnings"), p.warnings);
        readStrings(o.optJSONArray("placed"), p.placed);
        readStrings(o.optJSONArray("backups"), p.backups);
        if (!"idle".equals(p.state) && !"active".equals(p.state) && !"activating".equals(p.state)) {
            throw new IOException("invalid pack state");
        }
        for (String value : p.placed) validateRootName(value, p.kind);
        for (String value : p.backups) validateRootName(value, p.kind);
        JSONArray pl = o.optJSONArray("planned");
        if (pl != null) {
            for (int i = 0; i < pl.length(); i++) {
                JSONObject jo = pl.getJSONObject(i);
                Planned pn = new Planned();
                pn.root = jo.getString("root");
                validateRootName(pn.root, p.kind);
                String ex = jo.optString("existing", "");
                pn.existing = ex.isEmpty() ? null : ex;
                if (pn.existing != null) validateRootName(pn.existing, p.kind);
                p.planned.add(pn);
            }
        }
        return p;
    }
}
