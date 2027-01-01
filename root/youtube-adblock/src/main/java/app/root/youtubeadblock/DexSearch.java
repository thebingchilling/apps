package app.root.youtubeadblock;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

// What it looks for is in the README. Layout: source.android.com/docs/core/runtime/dex-format
final class DexSearch {
    static final class Target {
        final String className;
        final String method;
        final String caller;

        Target(String className, String method, String caller) {
            this.className = className;
            this.method = method;
            this.caller = caller;
        }
    }

    static final int CAR_CHECK = 0;
    static final String[] AD_MARKERS = {
            "TriggerBundle doesn't have the required metadata specified by the trigger ",
            "Server trigger activated when slot is not registered",
    };

    private static final int ACC_STATIC = 0x8;
    private static final int ACC_CONSTRUCTOR = 0x10000;
    private static final int OP_CONST_STRING = 0x1a;
    private static final int OP_CONST_STRING_JUMBO = 0x1b;
    private static final int OP_IF_EQZ = 0x38;
    private static final int OP_INVOKE_STATIC = 0x71;
    private static final int OP_INVOKE_STATIC_RANGE = 0x77;

    private final ByteBuffer dex;
    private int pos;

    private DexSearch(byte[] bytes) {
        dex = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    static Target[] find(String apkPath) throws IOException {
        Target[] found = new Target[1 + AD_MARKERS.length];
        boolean[] done = new boolean[found.length];
        try (ZipFile apk = new ZipFile(apkPath)) {
            for (int i = 1; !all(done); i++) {
                ZipEntry entry = apk.getEntry(i == 1 ? "classes.dex" : "classes" + i + ".dex");
                if (entry == null) break;
                new DexSearch(read(apk, entry)).scan(found, done);
            }
        }
        return found;
    }

    private static boolean all(boolean[] done) {
        for (boolean d : done) if (!d) return false;
        return true;
    }

    private static byte[] read(ZipFile apk, ZipEntry entry) throws IOException {
        byte[] bytes = new byte[(int) entry.getSize()];
        try (InputStream in = apk.getInputStream(entry)) {
            int off = 0;
            while (off < bytes.length) {
                int n = in.read(bytes, off, bytes.length - off);
                if (n < 0) throw new IOException("short read of " + entry.getName());
                off += n;
            }
        }
        return bytes;
    }

    // Unit scans aren't instruction-aligned: a second hit or wrong shape gives the target up.
    private void scan(Target[] found, boolean[] done) {
        int automotive = done[CAR_CHECK] ? -1 : findString("Android Automotive");
        int wear = automotive < 0 ? -1 : findString("Android Wear");
        int[] markers = new int[AD_MARKERS.length];
        for (int m = 0; m < markers.length; m++) markers[m] = done[m + 1] ? -1 : findString(AD_MARKERS[m]);

        int classDefsSize = dex.getInt(0x60);
        int classDefsOff = dex.getInt(0x64);
        for (int c = 0; c < classDefsSize; c++) {
            int classDataOff = dex.getInt(classDefsOff + c * 32 + 24);
            if (classDataOff == 0) continue;
            pos = classDataOff;
            int staticFields = uleb();
            int instanceFields = uleb();
            int directMethods = uleb();
            int methods = directMethods + uleb();
            for (int f = 0; f < (staticFields + instanceFields) * 2; f++) uleb();
            int methodIdx = 0;
            for (int m = 0; m < methods; m++) {
                if (m == directMethods) methodIdx = 0;
                methodIdx += uleb();
                int flags = uleb();
                int codeOff = uleb();
                if (codeOff == 0) continue;
                int saved = pos;
                if (wear >= 0 && (flags & ACC_CONSTRUCTOR) != 0 && (flags & ACC_STATIC) == 0) {
                    Target car = carCheck(methodIdx, codeOff, automotive, wear);
                    if (car != null) {
                        found[CAR_CHECK] = car;
                        done[CAR_CHECK] = true;
                        wear = -1;
                    }
                }
                for (int k = 0; k < markers.length; k++) {
                    if (markers[k] < 0 || !loadsString(codeOff, markers[k])) continue;
                    if (found[k + 1] == null && hasShape(methodIdx, "V", "Ljava/util/List;")) {
                        found[k + 1] = new Target(className(methodClass(methodIdx)), methodName(methodIdx), null);
                    } else {
                        found[k + 1] = null;
                        done[k + 1] = true;
                        markers[k] = -1;
                    }
                }
                pos = saved;
            }
        }
        for (int k = 0; k < markers.length; k++) {
            if (found[k + 1] != null) done[k + 1] = true;
        }
    }

    private boolean loadsString(int codeOff, int stringIdx) {
        int insns = codeOff + 16;
        int units = dex.getInt(codeOff + 12);
        for (int i = 0; i + 1 < units; i++) {
            if (constString(insns, i, units) == stringIdx) return true;
        }
        return false;
    }

    private Target carCheck(int methodIdx, int codeOff, int automotive, int wear) {
        int insns = codeOff + 16;
        int units = dex.getInt(codeOff + 12);
        int automotiveAt = -1;
        boolean hasWear = false;
        for (int i = 0; i + 1 < units; i++) {
            int str = constString(insns, i, units);
            if (str == wear) hasWear = true;
            if (str == automotive && automotiveAt < 0) automotiveAt = i;
        }
        if (!hasWear || automotiveAt < 4 || (unit(insns, automotiveAt - 2) & 0xff) != OP_IF_EQZ) return null;

        for (int q = automotiveAt - 5; q >= Math.max(0, automotiveAt - 8); q--) {
            int u = unit(insns, q);
            boolean oneArg = ((u & 0xff) == OP_INVOKE_STATIC && (u >>> 12) == 1)
                    || ((u & 0xff) == OP_INVOKE_STATIC_RANGE && (u >>> 8) == 1);
            if (!oneArg) continue;
            int called = unit(insns, q + 1);
            if (!hasShape(called, "Z", "Landroid/content/Context;")) continue;
            return new Target(className(methodClass(called)), methodName(called), className(methodClass(methodIdx)));
        }
        return null;
    }

    private int constString(int insns, int i, int units) {
        int u = unit(insns, i);
        if ((u & 0xff) == OP_CONST_STRING) return unit(insns, i + 1);
        if ((u & 0xff) == OP_CONST_STRING_JUMBO && i + 2 < units) {
            return unit(insns, i + 1) | (unit(insns, i + 2) << 16);
        }
        return -1;
    }

    private boolean hasShape(int methodIdx, String returns, String param) {
        int proto = dex.getInt(0x4c) + 12 * (dex.getShort(dex.getInt(0x5c) + methodIdx * 8 + 2) & 0xffff);
        if (!returns.equals(typeName(dex.getInt(proto + 4)))) return false;
        int params = dex.getInt(proto + 8);
        return params != 0 && dex.getInt(params) == 1 && param.equals(typeName(dex.getShort(params + 4) & 0xffff));
    }

    private int methodClass(int methodIdx) {
        return dex.getShort(dex.getInt(0x5c) + methodIdx * 8) & 0xffff;
    }

    private String methodName(int methodIdx) {
        return string(dex.getInt(dex.getInt(0x5c) + methodIdx * 8 + 4));
    }

    private String className(int typeIdx) {
        String descriptor = typeName(typeIdx);
        return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
    }

    private String typeName(int typeIdx) {
        return string(dex.getInt(dex.getInt(0x44) + typeIdx * 4));
    }

    // Dex sorts string_ids by content, so ASCII targets can be binary searched by byte.
    private int findString(String value) {
        byte[] target = value.getBytes(StandardCharsets.US_ASCII);
        int lo = 0;
        int hi = dex.getInt(0x38) - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int cmp = compare(mid, target);
            if (cmp == 0) return mid;
            if (cmp < 0) lo = mid + 1;
            else hi = mid - 1;
        }
        return -1;
    }

    private int compare(int stringIdx, byte[] target) {
        pos = dex.getInt(dex.getInt(0x3c) + stringIdx * 4);
        uleb();
        for (int i = 0; ; i++) {
            int b = dex.get(pos + i) & 0xff;
            int t = i < target.length ? target[i] & 0xff : 0;
            if (b != t || b == 0) return b - t;
        }
    }

    private String string(int stringIdx) {
        pos = dex.getInt(dex.getInt(0x3c) + stringIdx * 4);
        uleb();
        int end = pos;
        while (dex.get(end) != 0) end++;
        byte[] bytes = new byte[end - pos];
        dex.position(pos);
        dex.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private int unit(int insns, int i) {
        return dex.getShort(insns + i * 2) & 0xffff;
    }

    private int uleb() {
        int result = 0;
        int shift = 0;
        int b;
        do {
            b = dex.get(pos++) & 0xff;
            result |= (b & 0x7f) << shift;
            shift += 7;
        } while ((b & 0x80) != 0);
        return result;
    }
}
