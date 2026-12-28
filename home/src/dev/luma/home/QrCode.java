package dev.luma.home;

import android.graphics.Bitmap;
import android.graphics.Color;

import java.nio.charset.StandardCharsets;

/** Draws one short address as a QR code: version 3, medium error correction, which holds up to 42 letters. */
final class QrCode {
    private static final int SIZE = 29;
    private static final int DATA = 44, CHECK = 26;
    /** Medium error correction and mask 0, with their own check bits, as the standard lists them. */
    private static final int FORMAT = 0b101010000010010;
    /** Readers need this much empty space around the code. */
    private static final int QUIET = 4;

    private final boolean[][] dark = new boolean[SIZE][SIZE];
    private final boolean[][] fixed = new boolean[SIZE][SIZE];

    private QrCode() { }

    /** One pixel for each square, so the view has to enlarge it without smoothing. */
    static Bitmap of(String text) {
        QrCode code = new QrCode();
        code.drawPatterns();
        code.drawData(withCheck(data(text)));
        int side = SIZE + 2 * QUIET;
        Bitmap picture = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        picture.eraseColor(Color.WHITE);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if (code.dark[y][x]) {
                    picture.setPixel(x + QUIET, y + QUIET, Color.BLACK);
                }
            }
        }
        return picture;
    }

    /** The kind of text (4 bits), its length (8 bits), the letters, then filling. */
    private static int[] data(String text) {
        byte[] letters = text.getBytes(StandardCharsets.US_ASCII);
        if (letters.length > DATA - 2) {
            throw new IllegalArgumentException("Too long for this code");
        }
        int[] data = new int[DATA];
        data[0] = 0x40 | letters.length >> 4;
        data[1] = letters.length << 4 & 0xF0;
        for (int i = 0; i < letters.length; i++) {
            data[i + 1] |= letters[i] >> 4;
            data[i + 2] = letters[i] << 4 & 0xF0;
        }
        for (int i = letters.length + 2, fill = 0xEC; i < DATA; i++, fill ^= 0xEC ^ 0x11) {
            data[i] = fill;
        }
        return data;
    }

    /** Adds the Reed-Solomon check values, which let a camera read a partly hidden code. */
    private static int[] withCheck(int[] data) {
        int[] divisor = new int[CHECK];
        divisor[CHECK - 1] = 1;
        for (int i = 0, root = 1; i < CHECK; i++, root = times(root, 2)) {
            for (int j = 0; j < CHECK; j++) {
                divisor[j] = times(divisor[j], root) ^ (j + 1 < CHECK ? divisor[j + 1] : 0);
            }
        }
        int[] rest = new int[CHECK];
        for (int value : data) {
            int factor = value ^ rest[0];
            System.arraycopy(rest, 1, rest, 0, CHECK - 1);
            rest[CHECK - 1] = 0;
            for (int j = 0; j < CHECK; j++) {
                rest[j] ^= times(divisor[j], factor);
            }
        }
        int[] all = java.util.Arrays.copyOf(data, DATA + CHECK);
        System.arraycopy(rest, 0, all, DATA, CHECK);
        return all;
    }

    private static int times(int a, int b) {
        int product = 0;
        for (int bit = 7; bit >= 0; bit--) {
            product = product << 1 ^ (product >> 7) * 0x11D ^ (b >> bit & 1) * a;
        }
        return product;
    }

    private void drawPatterns() {
        for (int i = 0; i < SIZE; i++) {
            set(i, 6, i % 2 == 0);
            set(6, i, i % 2 == 0);
        }
        drawCorner(3, 3);
        drawCorner(SIZE - 4, 3);
        drawCorner(3, SIZE - 4);
        for (int y = -2; y <= 2; y++) {
            for (int x = -2; x <= 2; x++) {
                set(22 + x, 22 + y, Math.max(Math.abs(x), Math.abs(y)) != 1);
            }
        }
        for (int i = 0; i < 15; i++) {
            boolean on = (FORMAT >> i & 1) == 1;
            set(8, i < 6 ? i : i < 8 ? i + 1 : SIZE - 15 + i, on);
            set(i < 8 ? SIZE - 1 - i : i == 8 ? 7 : 14 - i, 8, on);
        }
        set(8, SIZE - 8, true);
    }

    private void drawCorner(int middleX, int middleY) {
        for (int y = -4; y <= 4; y++) {
            for (int x = -4; x <= 4; x++) {
                if (middleX + x >= 0 && middleX + x < SIZE && middleY + y >= 0 && middleY + y < SIZE) {
                    int ring = Math.max(Math.abs(x), Math.abs(y));
                    set(middleX + x, middleY + y, ring != 2 && ring != 4);
                }
            }
        }
    }

    private void set(int x, int y, boolean on) {
        dark[y][x] = on;
        fixed[y][x] = true;
    }

    /** Fills the free squares in pairs of columns, from the right, going up and down in turn. */
    private void drawData(int[] values) {
        int bit = 0;
        boolean up = true;
        for (int right = SIZE - 1; right > 0; right -= 2, up = !up) {
            if (right == 6) {
                right--; // The timing column is skipped.
            }
            for (int step = 0; step < SIZE; step++) {
                int y = up ? SIZE - 1 - step : step;
                for (int x = right; x >= right - 1; x--) {
                    if (!fixed[y][x]) {
                        boolean on = bit < values.length * 8 && (values[bit / 8] >> 7 - bit % 8 & 1) == 1;
                        dark[y][x] = on ^ (x + y) % 2 == 0;
                        bit++;
                    }
                }
            }
        }
    }
}
