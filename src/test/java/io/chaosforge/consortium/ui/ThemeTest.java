package io.chaosforge.consortium.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Font;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** 设计令牌测试：令牌齐备 + ui/ 下除 Theme 外无裸十六进制颜色字面量。 */
class ThemeTest {

    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");

    @Test
    void colorTokensComplete() {
        Set<String> tokens = Theme.colorTokens();
        for (String t : List.of(Theme.C_WINDOW, Theme.C_CARD, Theme.C_PRIMARY,
                Theme.C_SUCCESS, Theme.C_DANGER, Theme.C_WARNING, Theme.C_TEXT,
                Theme.C_MUTED, Theme.C_DIVIDER, Theme.C_SELECTED)) {
            assertTrue(tokens.contains(t), "缺少颜色令牌：" + t);
            assertNotNull(Theme.color(t));
        }
        assertEquals(0xF5, Theme.color(Theme.C_WINDOW).getRed());
        assertEquals(0x1F, Theme.color(Theme.C_PRIMARY).getRed());
        assertEquals(0xC6, Theme.color(Theme.C_DANGER).getRed());
        assertNotNull(Theme.color("unknown.token"));
    }

    @Test
    void spacingSizeAndFontTokens() {
        assertEquals(4, Theme.space("space.1"));
        assertEquals(8, Theme.SPACE_2);
        assertEquals(12, Theme.SPACE_3);
        assertEquals(16, Theme.SPACE_4);
        assertEquals(24, Theme.SPACE_6);
        assertEquals(32, Theme.SPACE_8);
        assertTrue(Theme.spaceTokens().containsAll(
                List.of("space.1", "space.2", "space.3", "space.4", "space.6", "space.8")));

        assertEquals(28, Theme.SIZE_NUMBER);
        assertEquals(13, Theme.SIZE_BODY);
        assertEquals(12, Theme.SIZE_LABEL);
        assertEquals(32, Theme.ROW_HEIGHT);
        assertTrue(Theme.sizeTokens().contains("font.number"));
        assertEquals(28, Theme.size("font.number"));

        assertEquals(4, Theme.radius(1));
        assertEquals(8, Theme.radius(2));
        assertEquals(12, Theme.radius(3));
        assertEquals(2, Theme.shadowOffset(2));

        Font f = Theme.font(13, Font.BOLD);
        assertEquals(13, f.getSize());
        assertEquals(Font.BOLD, f.getStyle());
        Font mono = Theme.monoFont(13, Font.PLAIN);
        assertEquals(Font.MONOSPACED, mono.getFamily());
        assertNotNull(Theme.cardBorder());
    }

    @Test
    void noRawHexColorOutsideTheme() throws Exception {
        Path uiDir = Path.of("src/main/java/io/chaosforge/consortium/ui");
        assertTrue(Files.isDirectory(uiDir), "未找到 ui 目录：" + uiDir.toAbsolutePath());
        try (Stream<Path> files = Files.walk(uiDir)) {
            for (Path p : files.filter(x -> x.toString().endsWith(".java")).toList()) {
                if (p.getFileName().toString().equals("Theme.java")) continue;
                String source = Files.readString(p, StandardCharsets.UTF_8);
                assertFalse(HEX.matcher(source).find(),
                        "裸十六进制颜色字面量出现在 " + p + "，请改用 Theme.color(令牌)");
            }
        }
    }

    @Test
    void unknownTokenFallsBackWithoutNull() {
        assertNotNull(Theme.color("no.such.token"));
        assertEquals(Theme.color(Theme.C_WINDOW), Theme.color("no.such.token"));
        assertEquals(Theme.SIZE_BODY, Theme.size("no.such.size"));
    }
}
