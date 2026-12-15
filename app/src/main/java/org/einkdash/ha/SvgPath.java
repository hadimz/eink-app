package org.einkdash.ha;

import android.graphics.Path;

/** Parses SVG path data (M L H V C S Q T A Z, absolute and relative) into an android.graphics.Path. */
final class SvgPath {
    private final String d;
    private int i;

    private SvgPath(String d) { this.d = d; }

    static Path parse(String d) {
        Path p = new Path();
        try {
            new SvgPath(d).run(p);
        } catch (RuntimeException ignored) {
            // Draw whatever parsed before the error.
        }
        return p;
    }

    private void run(Path p) {
        float x = 0, y = 0, startX = 0, startY = 0;
        float lastCx = 0, lastCy = 0; // last control point, for S and T
        char cmd = 0, prev = 0;
        while (true) {
            skipSeparators();
            if (i >= d.length()) break;
            char ch = d.charAt(i);
            if (Character.isLetter(ch)) {
                cmd = ch;
                i++;
            } else if (cmd == 0) {
                break;
            } else if (cmd == 'M') {
                cmd = 'L'; // extra pairs after a moveto are linetos
            } else if (cmd == 'm') {
                cmd = 'l';
            }
            boolean rel = Character.isLowerCase(cmd);
            float ox = rel ? x : 0, oy = rel ? y : 0;
            switch (Character.toUpperCase(cmd)) {
                case 'M':
                    x = ox + num();
                    y = oy + num();
                    p.moveTo(x, y);
                    startX = x;
                    startY = y;
                    break;
                case 'L':
                    x = ox + num();
                    y = oy + num();
                    p.lineTo(x, y);
                    break;
                case 'H':
                    x = ox + num();
                    p.lineTo(x, y);
                    break;
                case 'V':
                    y = oy + num();
                    p.lineTo(x, y);
                    break;
                case 'C': {
                    float x1 = ox + num(), y1 = oy + num(), x2 = ox + num(), y2 = oy + num();
                    x = ox + num();
                    y = oy + num();
                    p.cubicTo(x1, y1, x2, y2, x, y);
                    lastCx = x2;
                    lastCy = y2;
                    break;
                }
                case 'S': {
                    char pc = Character.toUpperCase(prev);
                    float x1 = pc == 'C' || pc == 'S' ? 2 * x - lastCx : x;
                    float y1 = pc == 'C' || pc == 'S' ? 2 * y - lastCy : y;
                    float x2 = ox + num(), y2 = oy + num();
                    x = ox + num();
                    y = oy + num();
                    p.cubicTo(x1, y1, x2, y2, x, y);
                    lastCx = x2;
                    lastCy = y2;
                    break;
                }
                case 'Q': {
                    float x1 = ox + num(), y1 = oy + num();
                    x = ox + num();
                    y = oy + num();
                    p.quadTo(x1, y1, x, y);
                    lastCx = x1;
                    lastCy = y1;
                    break;
                }
                case 'T': {
                    char pc = Character.toUpperCase(prev);
                    float x1 = pc == 'Q' || pc == 'T' ? 2 * x - lastCx : x;
                    float y1 = pc == 'Q' || pc == 'T' ? 2 * y - lastCy : y;
                    x = ox + num();
                    y = oy + num();
                    p.quadTo(x1, y1, x, y);
                    lastCx = x1;
                    lastCy = y1;
                    break;
                }
                case 'A': {
                    float rx = num(), ry = num(), rot = num();
                    boolean large = flag(), sweep = flag();
                    float nx = ox + num(), ny = oy + num();
                    arc(p, x, y, nx, ny, rx, ry, rot, large, sweep);
                    x = nx;
                    y = ny;
                    break;
                }
                case 'Z':
                    p.close();
                    x = startX;
                    y = startY;
                    break;
                default:
                    return;
            }
            prev = cmd;
        }
    }

    private void skipSeparators() {
        while (i < d.length()) {
            char c = d.charAt(i);
            if (c == ' ' || c == ',' || c == '\n' || c == '\t' || c == '\r') i++;
            else break;
        }
    }

    private float num() {
        skipSeparators();
        int start = i;
        if (i < d.length() && (d.charAt(i) == '-' || d.charAt(i) == '+')) i++;
        boolean dot = false, exp = false;
        while (i < d.length()) {
            char c = d.charAt(i);
            if (c >= '0' && c <= '9') {
                i++;
            } else if (c == '.' && !dot && !exp) {
                dot = true;
                i++;
            } else if ((c == 'e' || c == 'E') && !exp) {
                exp = true;
                i++;
                if (i < d.length() && (d.charAt(i) == '-' || d.charAt(i) == '+')) i++;
            } else {
                break;
            }
        }
        if (start == i) throw new IllegalStateException("number expected at " + i);
        return Float.parseFloat(d.substring(start, i));
    }

    /** Arc flags are single digits and may be packed without separators ("011"). */
    private boolean flag() {
        skipSeparators();
        char c = d.charAt(i++);
        return c == '1';
    }

    /** Endpoint arc -> cubic Béziers (SVG spec F.6). */
    private static void arc(Path p, float x0, float y0, float x, float y, float rx, float ry,
                            float angle, boolean large, boolean sweep) {
        if (rx == 0 || ry == 0) {
            p.lineTo(x, y);
            return;
        }
        rx = Math.abs(rx);
        ry = Math.abs(ry);
        double phi = Math.toRadians(angle), cos = Math.cos(phi), sin = Math.sin(phi);
        double dx = (x0 - x) / 2.0, dy = (y0 - y) / 2.0;
        double x1 = cos * dx + sin * dy, y1 = -sin * dx + cos * dy;
        double lambda = (x1 * x1) / (rx * rx) + (y1 * y1) / (ry * ry);
        if (lambda > 1) {
            double s = Math.sqrt(lambda);
            rx *= s;
            ry *= s;
        }
        double num = rx * rx * ry * ry - rx * rx * y1 * y1 - ry * ry * x1 * x1;
        double den = rx * rx * y1 * y1 + ry * ry * x1 * x1;
        double coef = (large != sweep ? 1 : -1) * Math.sqrt(Math.max(0, num / den));
        double cx1 = coef * rx * y1 / ry, cy1 = -coef * ry * x1 / rx;
        double cx = cos * cx1 - sin * cy1 + (x0 + x) / 2.0;
        double cy = sin * cx1 + cos * cy1 + (y0 + y) / 2.0;
        double th1 = Math.atan2((y1 - cy1) / ry, (x1 - cx1) / rx);
        double dth = Math.atan2((-y1 - cy1) / ry, (-x1 - cx1) / rx) - th1;
        if (sweep && dth < 0) dth += 2 * Math.PI;
        else if (!sweep && dth > 0) dth -= 2 * Math.PI;

        int segs = (int) Math.ceil(Math.abs(dth) / (Math.PI / 2));
        double delta = dth / segs;
        double t = 4.0 / 3.0 * Math.tan(delta / 4);
        double th = th1;
        for (int k = 0; k < segs; k++) {
            double c1 = Math.cos(th), s1 = Math.sin(th);
            double c2 = Math.cos(th + delta), s2 = Math.sin(th + delta);
            double ex1 = c1 - t * s1, ey1 = s1 + t * c1;
            double ex2 = c2 + t * s2, ey2 = s2 - t * c2;
            p.cubicTo(
                    (float) (cx + rx * (cos * ex1) - ry * (sin * ey1)), (float) (cy + rx * (sin * ex1) + ry * (cos * ey1)),
                    (float) (cx + rx * (cos * ex2) - ry * (sin * ey2)), (float) (cy + rx * (sin * ex2) + ry * (cos * ey2)),
                    (float) (cx + rx * (cos * c2) - ry * (sin * s2)), (float) (cy + rx * (sin * c2) + ry * (cos * s2)));
            th += delta;
        }
    }
}
