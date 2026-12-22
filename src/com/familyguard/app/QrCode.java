package com.familyguard.app;

import java.nio.charset.Charset;

/**
 * Minimal QR Code encoder (ISO/IEC 18004), written from scratch with no
 * dependencies so it can be dropped into this plain-Java Android project.
 *
 * <p>Fixed choices, which are all this app needs:</p>
 * <ul>
 *   <li>Byte mode, text encoded as UTF-8.</li>
 *   <li>Error correction level M (~15% damage tolerance).</li>
 *   <li>Smallest version in 1..40 that fits is selected automatically
 *       (version 40-M holds 2331 bytes, so 2331 ASCII characters).</li>
 *   <li>Mask pattern chosen by the standard penalty rules.</li>
 * </ul>
 *
 * <p>The result has no quiet zone; callers rendering it should add a
 * white border of at least 4 modules on every side.</p>
 */
final class QrCode {

    private static final int MIN_VERSION = 1;
    private static final int MAX_VERSION = 40;

    // Error correction level M tables, indexed by version (index 0 unused).
    private static final int[] ECC_CODEWORDS_PER_BLOCK = {
            -1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26,
            30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26,
            28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28,
            28, 28, 28, 28, 28, 28, 28, 28, 28
    };
    private static final int[] NUM_ECC_BLOCKS = {
            -1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5,
            5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17,
            17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33,
            34, 35, 38, 40, 43, 45, 47, 49
    };

    // Penalty weights from the QR specification.
    private static final int PENALTY_N1 = 3;
    private static final int PENALTY_N2 = 3;
    private static final int PENALTY_N3 = 40;
    private static final int PENALTY_N4 = 10;

    private final int version;
    private final int size;
    private final boolean[][] modules;     // modules[y][x], true = dark
    private final boolean[][] isFunction;  // function modules, not data

    private QrCode(int version) {
        this.version = version;
        this.size = version * 4 + 17;
        this.modules = new boolean[size][size];
        this.isFunction = new boolean[size][size];
    }

    /**
     * Encodes {@code text} as a QR code.
     *
     * @return module grid indexed [y][x], {@code true} = dark module,
     *         without a quiet zone; the side length is version*4+17
     * @throws IllegalArgumentException if the text is null or too long to
     *         fit in a version 40, level M, byte-mode QR code
     */
    static boolean[][] encode(String text) throws Exception {
        if (text == null) {
            throw new IllegalArgumentException("text == null");
        }
        byte[] data = text.getBytes(Charset.forName("UTF-8"));

        // Pick the smallest version whose data capacity fits the payload:
        // 4 mode bits + character-count bits + 8 bits per byte.
        int version = -1;
        for (int v = MIN_VERSION; v <= MAX_VERSION; v++) {
            int neededBits = 4 + charCountBits(v) + data.length * 8;
            if (neededBits <= numDataCodewords(v) * 8) {
                version = v;
                break;
            }
        }
        if (version < 0) {
            throw new IllegalArgumentException(
                    "Text too long for QR code version " + MAX_VERSION
                            + " level M: " + data.length + " UTF-8 bytes (max "
                            + maxByteLength() + ")");
        }

        byte[] codewords = addEccAndInterleave(
                buildDataCodewords(data, version), version);

        // Try every mask and keep the one with the lowest penalty score.
        QrCode best = null;
        int bestPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            QrCode qr = new QrCode(version);
            qr.drawFunctionPatterns();
            qr.drawCodewords(codewords);
            qr.applyMask(mask);
            qr.drawFormatBits(mask);
            int penalty = qr.penaltyScore();
            if (penalty < bestPenalty) {
                bestPenalty = penalty;
                best = qr;
            }
        }

        boolean[][] result = new boolean[best.size][];
        for (int y = 0; y < best.size; y++) {
            result[y] = best.modules[y].clone();
        }
        return result;
    }

    /** Largest UTF-8 byte length that fits in version 40, level M. */
    private static int maxByteLength() {
        return (numDataCodewords(MAX_VERSION) * 8
                - 4 - charCountBits(MAX_VERSION)) / 8;
    }

    /** Character-count field width for byte mode at this version. */
    private static int charCountBits(int version) {
        return version <= 9 ? 8 : 16;
    }

    // ------------------------------------------------------------------
    // Data codewords
    // ------------------------------------------------------------------

    /** Mode indicator + count + payload + terminator + pad bytes. */
    private static byte[] buildDataCodewords(byte[] data, int version) {
        int capacityBits = numDataCodewords(version) * 8;
        BitBuffer bits = new BitBuffer(capacityBits);
        bits.append(0x4, 4);                             // byte mode: 0100
        bits.append(data.length, charCountBits(version));
        for (byte b : data) {
            bits.append(b & 0xFF, 8);
        }
        // Terminator and padding to a byte boundary.
        bits.append(0, Math.min(4, capacityBits - bits.length()));
        bits.append(0, (8 - bits.length() % 8) % 8);
        // Alternating pad bytes 0xEC, 0x11 until capacity is full.
        for (int pad = 0xEC; bits.length() < capacityBits; pad ^= 0xEC ^ 0x11) {
            bits.append(pad, 8);
        }
        return bits.toBytes();
    }

    /** Splits data into blocks, appends Reed-Solomon ECC, interleaves. */
    private static byte[] addEccAndInterleave(byte[] data, int version) {
        int numBlocks = NUM_ECC_BLOCKS[version];
        int eccPerBlock = ECC_CODEWORDS_PER_BLOCK[version];
        int rawCodewords = numRawDataModules(version) / 8;
        int numShortBlocks = numBlocks - rawCodewords % numBlocks;
        int shortBlockLen = rawCodewords / numBlocks;

        byte[][] blocks = new byte[numBlocks][];
        int[] dataLens = new int[numBlocks];
        byte[] divisor = reedSolomonDivisor(eccPerBlock);
        int k = 0;
        for (int i = 0; i < numBlocks; i++) {
            int datLen = shortBlockLen - eccPerBlock
                    + (i >= numShortBlocks ? 1 : 0);
            dataLens[i] = datLen;
            byte[] block = new byte[datLen + eccPerBlock];
            System.arraycopy(data, k, block, 0, datLen);
            k += datLen;
            byte[] ecc = reedSolomonRemainder(block, datLen, divisor);
            System.arraycopy(ecc, 0, block, datLen, eccPerBlock);
            blocks[i] = block;
        }

        byte[] result = new byte[rawCodewords];
        int idx = 0;
        int maxDataLen = shortBlockLen - eccPerBlock + 1;
        for (int i = 0; i < maxDataLen; i++) {
            for (int b = 0; b < numBlocks; b++) {
                if (i < dataLens[b]) {
                    result[idx++] = blocks[b][i];
                }
            }
        }
        for (int i = 0; i < eccPerBlock; i++) {
            for (int b = 0; b < numBlocks; b++) {
                result[idx++] = blocks[b][dataLens[b] + i];
            }
        }
        return result;
    }

    /** Number of data codewords (excluding ECC) at this version, level M. */
    private static int numDataCodewords(int version) {
        return numRawDataModules(version) / 8
                - ECC_CODEWORDS_PER_BLOCK[version] * NUM_ECC_BLOCKS[version];
    }

    /** Number of modules available for data+ECC bits at this version. */
    private static int numRawDataModules(int version) {
        int result = (16 * version + 128) * version + 64;
        if (version >= 2) {
            int numAlign = version / 7 + 2;
            result -= (25 * numAlign - 10) * numAlign - 55;
            if (version >= 7) {
                result -= 36;  // two version-information blocks
            }
        }
        return result;
    }

    // ------------------------------------------------------------------
    // Reed-Solomon over GF(256) with primitive polynomial x^8+...+1 (0x11D)
    // ------------------------------------------------------------------

    private static byte[] reedSolomonDivisor(int degree) {
        byte[] result = new byte[degree];
        result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < result.length; j++) {
                result[j] = (byte) gfMultiply(result[j] & 0xFF, root);
                if (j + 1 < result.length) {
                    result[j] ^= result[j + 1];
                }
            }
            root = gfMultiply(root, 0x02);
        }
        return result;
    }

    private static byte[] reedSolomonRemainder(byte[] data, int dataLen,
                                               byte[] divisor) {
        byte[] result = new byte[divisor.length];
        for (int n = 0; n < dataLen; n++) {
            int factor = (data[n] ^ result[0]) & 0xFF;
            System.arraycopy(result, 1, result, 0, result.length - 1);
            result[result.length - 1] = 0;
            for (int i = 0; i < result.length; i++) {
                result[i] ^= (byte) gfMultiply(divisor[i] & 0xFF, factor);
            }
        }
        return result;
    }

    private static int gfMultiply(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            if (((y >>> i) & 1) != 0) {
                z ^= x;
            }
        }
        return z;
    }

    // ------------------------------------------------------------------
    // Drawing function patterns and data
    // ------------------------------------------------------------------

    private void drawFunctionPatterns() {
        // Timing patterns.
        for (int i = 0; i < size; i++) {
            setFunctionModule(6, i, i % 2 == 0);
            setFunctionModule(i, 6, i % 2 == 0);
        }
        // Finder patterns (with separators) at three corners.
        drawFinderPattern(3, 3);
        drawFinderPattern(size - 4, 3);
        drawFinderPattern(3, size - 4);
        // Alignment patterns, skipping the three finder corners.
        int[] align = alignmentPatternPositions();
        for (int i = 0; i < align.length; i++) {
            for (int j = 0; j < align.length; j++) {
                boolean corner = (i == 0 && j == 0)
                        || (i == 0 && j == align.length - 1)
                        || (i == align.length - 1 && j == 0);
                if (!corner) {
                    drawAlignmentPattern(align[j], align[i]);
                }
            }
        }
        drawFormatBits(0);  // reserve format modules; real mask drawn later
        if (version >= 7) {
            drawVersionInfo();
        }
    }

    private void drawFinderPattern(int cx, int cy) {
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                int x = cx + dx;
                int y = cy + dy;
                if (0 <= x && x < size && 0 <= y && y < size) {
                    setFunctionModule(x, y, dist != 2 && dist != 4);
                }
            }
        }
    }

    private void drawAlignmentPattern(int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                setFunctionModule(cx + dx, cy + dy,
                        Math.max(Math.abs(dx), Math.abs(dy)) != 1);
            }
        }
    }

    private int[] alignmentPatternPositions() {
        if (version == 1) {
            return new int[0];
        }
        int num = version / 7 + 2;
        int step = version == 32 ? 26
                : (version * 4 + num * 2 + 1) / (num * 2 - 2) * 2;
        int[] result = new int[num];
        result[0] = 6;
        int pos = size - 7;
        for (int i = num - 1; i >= 1; i--, pos -= step) {
            result[i] = pos;
        }
        return result;
    }

    /** Format information: level M indicator (00) + mask, BCH-protected. */
    private void drawFormatBits(int mask) {
        int data = mask;  // level M format bits are 00, so data = 00mmm
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;

        for (int i = 0; i <= 5; i++) {
            setFunctionModule(8, i, getBit(bits, i));
        }
        setFunctionModule(8, 7, getBit(bits, 6));
        setFunctionModule(8, 8, getBit(bits, 7));
        setFunctionModule(7, 8, getBit(bits, 8));
        for (int i = 9; i < 15; i++) {
            setFunctionModule(14 - i, 8, getBit(bits, i));
        }
        for (int i = 0; i < 8; i++) {
            setFunctionModule(size - 1 - i, 8, getBit(bits, i));
        }
        for (int i = 8; i < 15; i++) {
            setFunctionModule(8, size - 15 + i, getBit(bits, i));
        }
        setFunctionModule(8, size - 8, true);  // always-dark module
    }

    /** Version information blocks, present from version 7 upwards. */
    private void drawVersionInfo() {
        int rem = version;
        for (int i = 0; i < 12; i++) {
            rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
        }
        int bits = (version << 12) | rem;
        for (int i = 0; i < 18; i++) {
            boolean bit = getBit(bits, i);
            setFunctionModule(size - 11 + i % 3, i / 3, bit);
            setFunctionModule(i / 3, size - 11 + i % 3, bit);
        }
    }

    /** Places codeword bits in the standard two-column zigzag. */
    private void drawCodewords(byte[] data) {
        int totalBits = data.length * 8;
        int i = 0;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) {
                right = 5;  // skip the vertical timing column
            }
            for (int vert = 0; vert < size; vert++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int y = upward ? size - 1 - vert : vert;
                    if (!isFunction[y][x]) {
                        boolean dark = false;
                        if (i < totalBits) {
                            dark = getBit(data[i >>> 3] & 0xFF, 7 - (i & 7));
                            i++;
                        }
                        modules[y][x] = dark;  // remainder bits stay light
                    }
                }
            }
        }
    }

    private void applyMask(int mask) {
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                boolean invert;
                switch (mask) {
                    case 0: invert = (x + y) % 2 == 0; break;
                    case 1: invert = y % 2 == 0; break;
                    case 2: invert = x % 3 == 0; break;
                    case 3: invert = (x + y) % 3 == 0; break;
                    case 4: invert = (x / 3 + y / 2) % 2 == 0; break;
                    case 5: invert = x * y % 2 + x * y % 3 == 0; break;
                    case 6: invert = (x * y % 2 + x * y % 3) % 2 == 0; break;
                    case 7: invert = ((x + y) % 2 + x * y % 3) % 2 == 0; break;
                    default: throw new IllegalArgumentException("mask " + mask);
                }
                if (invert && !isFunction[y][x]) {
                    modules[y][x] = !modules[y][x];
                }
            }
        }
    }

    private void setFunctionModule(int x, int y, boolean dark) {
        modules[y][x] = dark;
        isFunction[y][x] = true;
    }

    private static boolean getBit(int value, int index) {
        return ((value >>> index) & 1) != 0;
    }

    // ------------------------------------------------------------------
    // Mask penalty scoring (the four rules from the specification)
    // ------------------------------------------------------------------

    private int penaltyScore() {
        int result = 0;
        int[] runHistory = new int[7];

        // Rule 1 + 3 applied to each row.
        for (int y = 0; y < size; y++) {
            boolean runColor = false;
            int runLen = 0;
            clear(runHistory);
            for (int x = 0; x < size; x++) {
                if (modules[y][x] == runColor) {
                    runLen++;
                    if (runLen == 5) {
                        result += PENALTY_N1;
                    } else if (runLen > 5) {
                        result++;
                    }
                } else {
                    addRunHistory(runLen, runHistory);
                    if (!runColor) {
                        result += countFinderLikePatterns(runHistory)
                                * PENALTY_N3;
                    }
                    runColor = modules[y][x];
                    runLen = 1;
                }
            }
            result += terminateAndCount(runColor, runLen, runHistory)
                    * PENALTY_N3;
        }

        // Rule 1 + 3 applied to each column.
        for (int x = 0; x < size; x++) {
            boolean runColor = false;
            int runLen = 0;
            clear(runHistory);
            for (int y = 0; y < size; y++) {
                if (modules[y][x] == runColor) {
                    runLen++;
                    if (runLen == 5) {
                        result += PENALTY_N1;
                    } else if (runLen > 5) {
                        result++;
                    }
                } else {
                    addRunHistory(runLen, runHistory);
                    if (!runColor) {
                        result += countFinderLikePatterns(runHistory)
                                * PENALTY_N3;
                    }
                    runColor = modules[y][x];
                    runLen = 1;
                }
            }
            result += terminateAndCount(runColor, runLen, runHistory)
                    * PENALTY_N3;
        }

        // Rule 2: same-colored 2x2 blocks.
        for (int y = 0; y < size - 1; y++) {
            for (int x = 0; x < size - 1; x++) {
                boolean color = modules[y][x];
                if (color == modules[y][x + 1]
                        && color == modules[y + 1][x]
                        && color == modules[y + 1][x + 1]) {
                    result += PENALTY_N2;
                }
            }
        }

        // Rule 4: deviation of the dark-module ratio from 50%.
        int dark = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (modules[y][x]) {
                    dark++;
                }
            }
        }
        int total = size * size;
        int k = (int) ((Math.abs(dark * 20L - total * 10L) + total - 1)
                / total) - 1;
        result += k * PENALTY_N4;
        return result;
    }

    private void addRunHistory(int runLen, int[] history) {
        if (history[0] == 0) {
            runLen += size;  // virtual white border before the first run
        }
        System.arraycopy(history, 0, history, 1, history.length - 1);
        history[0] = runLen;
    }

    private int terminateAndCount(boolean runColor, int runLen,
                                  int[] history) {
        if (runColor) {
            addRunHistory(runLen, history);
            runLen = 0;
        }
        runLen += size;  // virtual white border after the last run
        addRunHistory(runLen, history);
        return countFinderLikePatterns(history);
    }

    /** Counts 1:1:3:1:1 patterns with a 4-module light run on a side. */
    private static int countFinderLikePatterns(int[] history) {
        int n = history[1];
        boolean core = n > 0
                && history[2] == n
                && history[3] == n * 3
                && history[4] == n
                && history[5] == n;
        int count = 0;
        if (core && history[0] >= n * 4 && history[6] >= n) {
            count++;
        }
        if (core && history[6] >= n * 4 && history[0] >= n) {
            count++;
        }
        return count;
    }

    private static void clear(int[] array) {
        for (int i = 0; i < array.length; i++) {
            array[i] = 0;
        }
    }

    // ------------------------------------------------------------------
    // Small growable bit buffer for assembling data codewords
    // ------------------------------------------------------------------

    private static final class BitBuffer {
        private final boolean[] bits;
        private int length;

        BitBuffer(int capacityBits) {
            this.bits = new boolean[capacityBits];
        }

        void append(int value, int bitCount) {
            for (int i = bitCount - 1; i >= 0; i--) {
                bits[length++] = ((value >>> i) & 1) != 0;
            }
        }

        int length() {
            return length;
        }

        byte[] toBytes() {
            byte[] result = new byte[length / 8];
            for (int i = 0; i < length; i++) {
                if (bits[i]) {
                    result[i >>> 3] |= (byte) (1 << (7 - (i & 7)));
                }
            }
            return result;
        }
    }
}
