package io.chaosforge.consortium.ui;

import java.awt.Color;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.border.Border;

/**
 * 设计令牌集中定义（本包唯一允许出现颜色字面量的类）。
 *
 * <p>对齐 {@code docs/concepts/visual-target.md} 的视觉目标卡与上层
 * {@code uis/UI_BASELINE.md} 的硬约束：令牌先行、一屏一个主角、七态齐备、
 * 中文系统字体栈、数字等宽、表格行高 32px。
 *
 * <p>所有 {@link Color} 常量均为 private，外部只能通过 {@link #color(String)}
 * 按令牌名取用；禁止在其它 UI 类中散落裸色值。
 */
public final class Theme {

    private Theme() {}

    // ---- 颜色令牌名（对外只暴露名字，不暴露 Color 实例） ----

    /** 窗口底色。 */
    public static final String C_WINDOW = "window.bg";
    /** 卡片与表格底色。 */
    public static final String C_CARD = "card.bg";
    /** 主色：主按钮、选中态、链接。 */
    public static final String C_PRIMARY = "color.primary";
    /** 成功 / 已投产。 */
    public static final String C_SUCCESS = "color.success";
    /** 拒收与失败。 */
    public static final String C_DANGER = "color.danger";
    /** 需人工确认的橙色标记。 */
    public static final String C_WARNING = "color.warning";
    /** 主文字。 */
    public static final String C_TEXT = "text.primary";
    /** 次要文字。 */
    public static final String C_MUTED = "text.secondary";
    /** 分隔线。 */
    public static final String C_DIVIDER = "border.divider";
    /** 选中行底色。 */
    public static final String C_SELECTED = "row.selected";
    /** 卡片投影（带透明度，用于三级阴影的底层）。 */
    public static final String C_SHADOW = "shadow.soft";
    /** 骨架占位底色。 */
    public static final String C_SKELETON = "skeleton.bg";
    /** 警告行浅底（歧义高亮）。 */
    public static final String C_WARNING_BG = "row.warningBg";
    /** 成功浅底（状态徽标）。 */
    public static final String C_SUCCESS_BG = "badge.successBg";
    /** 危险浅底（状态徽标）。 */
    public static final String C_DANGER_BG = "badge.dangerBg";

    // ---- 颜色值：全部 private，只通过方法暴露 ----

    private static final Color WINDOW_BG = new Color(0xF5, 0xF7, 0xFA);
    private static final Color CARD_BG = new Color(0xFF, 0xFF, 0xFF);
    private static final Color PRIMARY = new Color(0x1F, 0x6F, 0xEB);
    private static final Color SUCCESS = new Color(0x2E, 0x7D, 0x32);
    private static final Color DANGER = new Color(0xC6, 0x28, 0x28);
    private static final Color WARNING = new Color(0xE0, 0x8A, 0x00);
    private static final Color TEXT = new Color(0x1A, 0x1F, 0x24);
    private static final Color MUTED = new Color(0x5A, 0x66, 0x73);
    private static final Color DIVIDER = new Color(0xE3, 0xE8, 0xEF);
    private static final Color SELECTED = new Color(0xEA, 0xF2, 0xFE);
    private static final Color SHADOW = new Color(0x1F, 0x2D, 0x3D, 26);
    private static final Color SKELETON = new Color(0xEC, 0xF0, 0xF5);
    private static final Color WARNING_BG = new Color(0xFF, 0xF4, 0xE0);
    private static final Color SUCCESS_BG = new Color(0xE8, 0xF5, 0xE9);
    private static final Color DANGER_BG = new Color(0xFD, 0xEC, 0xEC);

    private static final Map<String, Color> COLORS = new LinkedHashMap<>();

    static {
        COLORS.put(C_WINDOW, WINDOW_BG);
        COLORS.put(C_CARD, CARD_BG);
        COLORS.put(C_PRIMARY, PRIMARY);
        COLORS.put(C_SUCCESS, SUCCESS);
        COLORS.put(C_DANGER, DANGER);
        COLORS.put(C_WARNING, WARNING);
        COLORS.put(C_TEXT, TEXT);
        COLORS.put(C_MUTED, MUTED);
        COLORS.put(C_DIVIDER, DIVIDER);
        COLORS.put(C_SELECTED, SELECTED);
        COLORS.put(C_SHADOW, SHADOW);
        COLORS.put(C_SKELETON, SKELETON);
        COLORS.put(C_WARNING_BG, WARNING_BG);
        COLORS.put(C_SUCCESS_BG, SUCCESS_BG);
        COLORS.put(C_DANGER_BG, DANGER_BG);
    }

    /** 按令牌名取颜色；未知令牌回退到窗口底色，绝不返回 null。 */
    public static Color color(String token) {
        Color c = COLORS.get(token);
        return c != null ? c : WINDOW_BG;
    }

    /** 全部颜色令牌名（只读，供测试断言令牌齐备）。 */
    public static Set<String> colorTokens() {
        return Collections.unmodifiableSet(COLORS.keySet());
    }

    // ---- 间距令牌：4 / 8 / 12 / 16 / 24 / 32 ----

    /** 图标与文字间距。 */
    public static final int SPACE_1 = 4;
    /** 相邻控件、紧凑单元格。 */
    public static final int SPACE_2 = 8;
    /** 表单行内间距、分栏间距。 */
    public static final int SPACE_3 = 12;
    /** 卡片内边距、常规区块间距。 */
    public static final int SPACE_4 = 16;
    /** 区块之间。 */
    public static final int SPACE_6 = 24;
    /** 大区块之间。 */
    public static final int SPACE_8 = 32;

    private static final Map<String, Integer> SPACES = new LinkedHashMap<>();

    static {
        SPACES.put("space.1", SPACE_1);
        SPACES.put("space.2", SPACE_2);
        SPACES.put("space.3", SPACE_3);
        SPACES.put("space.4", SPACE_4);
        SPACES.put("space.6", SPACE_6);
        SPACES.put("space.8", SPACE_8);
    }

    /** 按令牌名取间距；未知令牌回退到 8。 */
    public static int space(String token) {
        Integer v = SPACES.get(token);
        return v != null ? v : SPACE_2;
    }

    /** 全部间距令牌名。 */
    public static Set<String> spaceTokens() {
        return Collections.unmodifiableSet(SPACES.keySet());
    }

    // ---- 圆角与阴影三级 ----

    /** 一级圆角：小控件。 */
    public static final int RADIUS_1 = 4;
    /** 二级圆角：卡片。 */
    public static final int RADIUS_2 = 8;
    /** 三级圆角：弹窗与抽屉。 */
    public static final int RADIUS_3 = 12;

    /** 按级别取圆角（1/2/3），越界回退到二级。 */
    public static int radius(int level) {
        return switch (level) {
            case 1 -> RADIUS_1;
            case 3 -> RADIUS_3;
            default -> RADIUS_2;
        };
    }

    /** 阴影偏移三级（像素），供卡片与弹窗绘制投影。 */
    public static int shadowOffset(int level) {
        return switch (level) {
            case 1 -> 1;
            case 3 -> 4;
            default -> 2;
        };
    }

    // ---- 字号与排版 ----

    /** 数字卡字号（加粗）。 */
    public static final int SIZE_NUMBER = 28;
    /** 正文 / 表格正文字号。 */
    public static final int SIZE_BODY = 13;
    /** 标签 / 表头字号。 */
    public static final int SIZE_LABEL = 12;
    /** 区块标题字号。 */
    public static final int SIZE_TITLE = 16;
    /** 页面主标题字号。 */
    public static final int SIZE_PAGE_TITLE = 20;

    /** 表格行高（紧凑档 32px，见视觉目标卡）。 */
    public static final int ROW_HEIGHT = 32;
    /** 表头行高。 */
    public static final int HEADER_HEIGHT = 32;

    private static final Map<String, Integer> SIZES = new LinkedHashMap<>();

    static {
        SIZES.put("font.number", SIZE_NUMBER);
        SIZES.put("font.body", SIZE_BODY);
        SIZES.put("font.label", SIZE_LABEL);
        SIZES.put("font.title", SIZE_TITLE);
        SIZES.put("font.pageTitle", SIZE_PAGE_TITLE);
    }

    /** 按令牌名取字号；未知令牌回退到正文。 */
    public static int size(String token) {
        Integer v = SIZES.get(token);
        return v != null ? v : SIZE_BODY;
    }

    /** 全部字号令牌名。 */
    public static Set<String> sizeTokens() {
        return Collections.unmodifiableSet(SIZES.keySet());
    }

    /** 中文系统字体栈：苹方 → 微软雅黑 → SansSerif（按本机可用字体择一）。 */
    private static volatile String chineseFamily;

    /** 解析本机可用的中文字体族（无头环境同样可用）。 */
    private static String chineseFontFamily() {
        String cached = chineseFamily;
        if (cached != null) return cached;
        String resolved = Font.SANS_SERIF;
        try {
            Set<String> available = new HashSet<>(
                    Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment()
                            .getAvailableFontFamilyNames()));
            for (String candidate : Arrays.asList("PingFang SC", "Microsoft YaHei", "SansSerif")) {
                if (available.contains(candidate)) {
                    resolved = candidate;
                    break;
                }
            }
        } catch (Throwable ignored) {
            // 极端图形环境下回退到逻辑字体，不让界面构造失败。
        }
        chineseFamily = resolved;
        return resolved;
    }

    /** 中文界面字体工厂。 */
    public static Font font(int size, int style) {
        return new Font(chineseFontFamily(), style, size);
    }

    /** 等宽数字字体工厂（表格数值列、数字卡，保证上下对齐）。 */
    public static Font monoFont(int size, int style) {
        return new Font(Font.MONOSPACED, style, size);
    }

    // ---- 边框工厂 ----

    /** 通用细边框 + 卡片内边距（hairline 分层，不用大色块）。 */
    public static Border cardBorder() {
        return BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(color(C_DIVIDER), 1),
                BorderFactory.createEmptyBorder(SPACE_4, SPACE_4, SPACE_4, SPACE_4));
    }

    /** 仅内边距的边框（自绘圆角卡片用，避免与手绘 hairline 重复）。 */
    public static Border cardPadding() {
        return BorderFactory.createEmptyBorder(SPACE_4, SPACE_4, SPACE_4, SPACE_4);
    }

    /** 表格单元格内边距（行高由行高令牌控制）。 */
    public static Border cellPadding() {
        return BorderFactory.createEmptyBorder(SPACE_1, SPACE_2, SPACE_1, SPACE_2);
    }
}
