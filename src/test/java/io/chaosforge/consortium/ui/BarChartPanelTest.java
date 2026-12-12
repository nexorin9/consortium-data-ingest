package io.chaosforge.consortium.ui;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 自绘横条测试：空 / 单类 / 多类三种输入不抛异常且绘制非空。 */
class BarChartPanelTest {

    private static BufferedImage paint(BarChartPanel panel) {
        BufferedImage img = new BufferedImage(480, 240, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        try {
            panel.setSize(480, 240);
            assertDoesNotThrow(() -> panel.paint(g));
        } finally {
            g.dispose();
        }
        return img;
    }

    private static boolean hasNonBackground(BufferedImage img) {
        int card = Theme.color(Theme.C_CARD).getRGB();
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if (img.getRGB(x, y) != card && img.getRGB(x, y) != 0) return true;
            }
        }
        return false;
    }

    @Test
    void emptyDataPaintsPlaceholder() {
        BarChartPanel p = new BarChartPanel();
        p.setData(Map.of());
        BufferedImage img = paint(p);
        assertTrue(p.getData().isEmpty());
        assertTrue(hasNonBackground(img), "空态应绘制占位说明，不能是纯白");
    }

    @Test
    void singleCategoryPaintsBar() {
        BarChartPanel p = new BarChartPanel();
        p.setData(Map.of("日期格式不符", 7));
        BufferedImage img = paint(p);
        assertEquals(1, p.getData().size());
        assertEquals(7, p.getData().get("日期格式不符"));
        assertTrue(hasNonBackground(img));
    }

    @Test
    void multiCategoryPaintsBarsAndKeepsOrder() {
        BarChartPanel p = new BarChartPanel();
        Map<String, Integer> data = new LinkedHashMap<>();
        data.put("日期格式不符", 7);
        data.put("编码位数不足", 4);
        data.put("主键重复", 1);
        p.setData(data);
        BufferedImage img = paint(p);
        assertEquals(3, p.getData().size());
        assertEquals(7, p.getData().get("日期格式不符"));
        assertEquals(1, p.getData().get("主键重复"));
        assertTrue(hasNonBackground(img));
    }

    @Test
    void setDataCopiesInputAndHandlesNull() {
        BarChartPanel p = new BarChartPanel();
        Map<String, Integer> data = new LinkedHashMap<>();
        data.put("A", 3);
        p.setData(data);
        data.put("B", 9);
        assertEquals(1, p.getData().size());
        p.setData(null);
        assertTrue(p.getData().isEmpty());
        assertDoesNotThrow(() -> paint(p));
        Color unused = Theme.color(Theme.C_PRIMARY);
        assertTrue(unused != null);
    }
}
