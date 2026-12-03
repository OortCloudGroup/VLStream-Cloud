package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.ruoyi.common.exception.ServiceException;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;

/** Renders the model's ordered drawing primitives into an ordinary uploadable cover. */
final class AlgorithmCoverIllustration {
    private static final int WIDTH = 480;
    private static final int HEIGHT = 320;
    private static final int SCALE = 2;

    private AlgorithmCoverIllustration() {}

    static String instructions() {
        return "cover 是你为本算法原创设计的无文字横向场景插画，画布 480×320，原点在左上。"
            + "选择一到两个能一眼看出算法用途的主体作为近景，占画面高度一半以上，突出其轮廓、动作和关键部件。"
            + "背景简化成少量低对比度轮廓。主体五官、服装或设备细节只在能体现业务时添加。"
            + "先设计构图，再按从远到近、从主体到细节的顺序用约 18–32 个图形绘制。"
            + "注意前后遮挡、比例和色彩对比，使用协调配色。避免仅画几何装饰或通用图标。"
            + "cover 格式为 {\"background\":\"#RRGGBB\",\"shapes\":[...]}。"
            + "每个图形是一个数组，第二项是 #RRGGBB 颜色，其余均为数字。仅支持以下格式："
            + "[\"rect\",颜色,x,y,宽,高] 可在末尾追加圆角半径；"
            + "[\"ellipse\",颜色,x,y,宽,高] 的 x,y 是外接矩形左上角；"
            + "[\"box\",颜色,x,y,宽,高,线宽] 绘制空心检测框，必须用它画检测框，放在所有主体之后，框线准确围住目标；"
            + "[\"polygon\",颜色,x1,y1,x2,y2,x3,y3,...] 填充多边形；"
            + "[\"line\",颜色,线宽,x1,y1,x2,y2,...] 按顺序连接各点。"
            + "用直线描边时只有经过的边有颜色。坐标请用画布单位。";
    }

    static String renderPng(JsonNode cover) {
        if (cover == null || !cover.isObject()) throw invalid();
        Color background = color(cover.path("background"));
        JsonNode shapes = cover.path("shapes");
        if (!shapes.isArray() || shapes.size() < 1 || shapes.size() > 80) throw invalid();

        BufferedImage image = new BufferedImage(WIDTH * SCALE, HEIGHT * SCALE, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.scale(SCALE, SCALE);
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setColor(background);
            graphics.fillRect(0, 0, WIDTH, HEIGHT);
            int drawn = 0;
            for (JsonNode shape : shapes) {
                try {
                    draw(graphics, shape);
                    drawn++;
                } catch (ServiceException invalidPrimitive) {
                    // One malformed detail must not discard an otherwise usable model illustration.
                }
            }
            if (drawn == 0 || drawn * 2 < shapes.size()) throw invalid();
        } finally {
            graphics.dispose();
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (!ImageIO.write(image, "png", output)) throw new IOException("PNG writer unavailable");
            return Base64.getEncoder().encodeToString(output.toByteArray());
        } catch (IOException failure) {
            throw new ServiceException("生成算法封面 PNG 失败");
        }
    }

    private static void draw(Graphics2D graphics, JsonNode shape) {
        if (!shape.isArray() || shape.size() < 6 || shape.size() > 131) throw invalid();
        String kind = shape.path(0).asText();
        graphics.setColor(color(shape.path(1)));
        if ("polygon".equals(kind) || "line".equals(kind)) {
            boolean line = "line".equals(kind);
            int start = line ? 3 : 2;
            int count = shape.size() - start;
            if ((count & 1) != 0 || count < (line ? 4 : 6)) throw invalid();
            Path2D.Double path = new Path2D.Double();
            path.moveTo(number(shape, start), number(shape, start + 1));
            for (int index = start + 2; index < shape.size(); index += 2) {
                path.lineTo(number(shape, index), number(shape, index + 1));
            }
            if (line) {
                double width = number(shape, 2);
                if (width <= 0 || width > 64) throw invalid();
                graphics.setStroke(new BasicStroke((float) width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                graphics.draw(path);
            } else {
                path.closePath();
                graphics.fill(path);
            }
            return;
        }
        double x = number(shape, 2);
        double y = number(shape, 3);
        double width = number(shape, 4);
        double height = number(shape, 5);
        if (width <= 0 || height <= 0) throw invalid();
        if ("ellipse".equals(kind) && shape.size() == 6) {
            graphics.fill(new Ellipse2D.Double(x, y, width, height));
        } else if ("box".equals(kind) && (shape.size() == 6 || shape.size() == 7)) {
            double stroke = shape.size() == 7 ? number(shape, 6) : 2;
            if (stroke <= 0 || stroke > 16) throw invalid();
            graphics.setStroke(new BasicStroke((float) stroke));
            graphics.draw(new Rectangle2D.Double(x, y, width, height));
        } else if ("rect".equals(kind) && shape.size() <= 7) {
            double radius = shape.size() == 7 ? number(shape, 6) : 0;
            if (radius < 0) throw invalid();
            graphics.fill(new RoundRectangle2D.Double(x, y, width, height, radius * 2, radius * 2));
        } else {
            throw invalid();
        }
    }

    private static double number(JsonNode shape, int index) {
        JsonNode node = shape.path(index);
        double value = node.asDouble();
        if (!node.isNumber() || !Double.isFinite(value) || Math.abs(value) > 2048) throw invalid();
        return value;
    }

    private static Color color(JsonNode node) {
        String value = node.asText().trim();
        if (value.matches("#[0-9a-fA-F]{3}")) {
            value = "#" + value.charAt(1) + value.charAt(1) + value.charAt(2) + value.charAt(2)
                + value.charAt(3) + value.charAt(3);
        }
        if (!value.matches("#[0-9a-fA-F]{6}")) throw invalid();
        return Color.decode(value);
    }

    private static ServiceException invalid() {
        return new ServiceException("OortCloud 返回的插画绘图数据无效，请重新生成");
    }
}
