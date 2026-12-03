package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class AlgorithmCoverIllustrationTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void paintsTheActualModelGeometryInOrder() throws Exception {
        JsonNode cover = json.readTree("{\"background\":\"#001122\",\"shapes\":["
            + "[\"rect\",\"#ff0000\",10,10,60,60,3],"
            + "[\"ellipse\",\"#00ff00\",20,20,40,40],"
            + "[\"polygon\",\"#0000ff\",80,80,120,80,120,120],"
            + "[\"line\",\"#eeeeee\",4,10,120,60,120,60,150],"
            + "[\"box\",\"#ccddee\",5,5,70,70,2]]}");
        byte[] bytes = Base64.getDecoder().decode(AlgorithmCoverIllustration.renderPng(cover));
        BufferedImage png = ImageIO.read(new ByteArrayInputStream(bytes));
        assertEquals(960, png.getWidth());
        assertEquals(640, png.getHeight());
        assertEquals(0x001122, png.getRGB(4, 4) & 0xffffff);
        assertEquals(0xff0000, png.getRGB(30, 30) & 0xffffff);
        assertEquals(0x00ff00, png.getRGB(80, 80) & 0xffffff);
        assertEquals(0x0000ff, png.getRGB(220, 180) & 0xffffff);
        assertEquals(0xeeeeee, png.getRGB(66, 240) & 0xffffff);
        assertEquals(0xccddee, png.getRGB(10, 60) & 0xffffff);
    }

    @Test
    void preservesTheSceneWhenOneModelDetailIsMalformed() throws Exception {
        JsonNode cover = json.readTree("{\"background\":\"#123\",\"shapes\":["
            + "[\"rect\",\"#0f0\",10,10,40,40],"
            + "[\"polygon\",\"#444444\",2,3,4],"
            + "[\"box\",\"#f00\",5,5,50,50]]}");
        byte[] bytes = Base64.getDecoder().decode(AlgorithmCoverIllustration.renderPng(cover));
        BufferedImage png = ImageIO.read(new ByteArrayInputStream(bytes));
        assertEquals(0x00ff00, png.getRGB(60, 60) & 0xffffff);
        assertEquals(0xff0000, png.getRGB(10, 60) & 0xffffff);
    }

    @Test
    void rejectsIncompleteOrUnsupportedDrawingInstructions() throws Exception {
        for (String shape : new String[]{"[\"image\",\"external\",0,0,20,20]",
            "[\"line\",\"#ffffff\",0,0,0,20,20]", "[\"ellipse\",\"#ffffff\",0,0,999999,20]",
            "[\"polygon\",\"#ffffff\",1,2,3,4,5]"}) {
            JsonNode cover = json.readTree("{\"background\":\"#000000\",\"shapes\":[" + shape + "]}");
            assertThrows(ServiceException.class, () -> AlgorithmCoverIllustration.renderPng(cover));
        }
    }
}
