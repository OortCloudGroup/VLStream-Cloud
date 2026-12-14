package com.ruoyi.vlstream.test.vlstream.data;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.data.SmartAnnotationRequests.Box;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/** Image edges use continuous coordinates. Mask pixels are mapped at their centers. */
final class SampleTransform {
    static final List<String> OPERATIONS = Arrays.asList("rotate90", "rotate180", "rotate270", "flipX", "flipY",
        "crop", "brighten", "darken", "saturate", "desaturate");
    private final String operation;
    private final AffineTransform matrix = new AffineTransform();
    private final int width;
    private final int height;

    SampleTransform(String operation, int w, int h) {
        if (!OPERATIONS.contains(operation)) throw new ServiceException("不支持的增强操作");
        this.operation = operation;
        boolean swap = "rotate90".equals(operation) || "rotate270".equals(operation);
        width = swap ? h : "crop".equals(operation) ? Math.max(1, (int) Math.round(w * .8)) : w;
        height = swap ? w : "crop".equals(operation) ? Math.max(1, (int) Math.round(h * .8)) : h;
        switch (operation) {
            case "rotate90": matrix.setTransform(0, 1, -1, 0, h, 0); break;
            case "rotate180": matrix.setTransform(-1, 0, 0, -1, w, h); break;
            case "rotate270": matrix.setTransform(0, -1, 1, 0, 0, w); break;
            case "flipX": matrix.setTransform(-1, 0, 0, 1, w, 0); break;
            case "flipY": matrix.setTransform(1, 0, 0, -1, 0, h); break;
            case "crop": matrix.translate(-((w - width) / 2), -((h - height) / 2)); break;
            default: break;
        }
    }

    BufferedImage apply(BufferedImage image) {
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = result.createGraphics();
        try { graphics.drawImage(image, matrix, null); }
        finally { graphics.dispose(); }
        if (matrix.isIdentity() && !"crop".equals(operation)) {
            double brightness = "brighten".equals(operation) ? 1.2 : "darken".equals(operation) ? .8 : 1;
            double saturation = "saturate".equals(operation) ? 1.3 : "desaturate".equals(operation) ? .7 : 1;
            int[] row = new int[width];
            for (int y = 0; y < height; y++) {
                result.getRGB(0, y, width, 1, row, 0, width);
                for (int x = 0; x < width; x++) {
                    int r = row[x] >> 16 & 255, g = row[x] >> 8 & 255, b = row[x] & 255;
                    double offset = (.213 * r + .715 * g + .072 * b) * (1 - saturation);
                    row[x] = channel(r * brightness * saturation + offset) << 16
                        | channel(g * brightness * saturation + offset) << 8
                        | channel(b * brightness * saturation + offset);
                }
                result.setRGB(0, y, width, 1, row, 0, width);
            }
        }
        return result;
    }

    private static int channel(double value) {
        return Math.max(0, Math.min(255, (int) Math.round(value)));
    }

    List<Box> apply(String kind, List<Box> boxes) {
        AnnotationTaskType type = AnnotationTaskType.of(kind);
        if (type == AnnotationTaskType.CLASSIFICATION) return boxes;
        List<Box> result = new ArrayList<>();
        Rectangle2D canvas = new Rectangle2D.Double(0, 0, width, height);
        for (Box source : boxes) {
            Rectangle2D bounds = new Rectangle2D.Double(source.getX(), source.getY(), source.getWidth(), source.getHeight());
            Rectangle2D clipped = matrix.createTransformedShape(bounds).getBounds2D().createIntersection(canvas);
            if (clipped.isEmpty()) continue;
            Box target = new Box();
            target.setLabelId(source.getLabelId());
            target.setConfidence(source.getConfidence());
            target.setX(clipped.getX());
            target.setY(clipped.getY());
            target.setWidth(clipped.getWidth());
            target.setHeight(clipped.getHeight());
            if (type.isMask() && !mapMask(source, target)) continue;
            result.add(target);
        }
        if (!result.isEmpty()) AnnotationPayloads.validate(kind, result, width, height);
        return result;
    }

    private boolean mapMask(Box source, Box target) {
        int w = source.getWidth().intValue(), h = source.getHeight().intValue();
        int tw = target.getWidth().intValue(), th = target.getHeight().intValue();
        BitSet input = AnnotationMask.decode(source.getMaskData(), w, h);
        BitSet output = new BitSet(tw * th);
        double[] point = new double[2];
        for (int i = input.nextSetBit(0); i >= 0; i = input.nextSetBit(i + 1)) {
            point[0] = source.getX() + i % w + .5;
            point[1] = source.getY() + i / w + .5;
            matrix.transform(point, 0, point, 0, 1);
            int x = (int) Math.floor(point[0] - target.getX());
            int y = (int) Math.floor(point[1] - target.getY());
            if (x >= 0 && x < tw && y >= 0 && y < th) output.set(y * tw + x);
        }
        if (output.isEmpty()) return false;
        target.setMaskData(AnnotationMask.encode(output, tw, th));
        return true;
    }
}
