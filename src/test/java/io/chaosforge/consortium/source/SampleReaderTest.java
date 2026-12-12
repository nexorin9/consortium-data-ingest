package io.chaosforge.consortium.source;

import io.chaosforge.consortium.common.Dtos.SampleTable;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** SampleReader 单测：编码判定、分隔符判定与「原样保留」四条不变量。 */
class SampleReaderTest {

    @TempDir
    Path tempDir;

    private static SampleTable read(String text) {
        return SampleReader.read(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void quotedDelimiterAndNewlineArePreserved() {
        String text = "id,note\n1,\"第一行,含逗号\n第二行\"\n";
        SampleTable t = read(text);
        assertEquals(2, t.columnCount());
        assertEquals(1, t.rowCount());
        assertEquals("第一行,含逗号\n第二行", t.cell(0, 1));
    }

    @Test
    void doubledQuotesAreUnescapedOnce() {
        SampleTable t = read("name,quote\n甲,\"他说\"\"你好\"\"\"\n");
        assertEquals("他说\"你好\"", t.cell(0, 1));
    }

    @Test
    void longFieldIsNotTruncated() {
        String longValue = "长".repeat(5000);
        SampleTable t = read("id,value\n1," + longValue + "\n");
        assertEquals(5000, t.cell(0, 1).length());
        assertEquals(longValue, t.cell(0, 1));
    }

    @Test
    void emptyHeaderLineKeepsSingleEmptyColumnName() {
        SampleTable t = read("\n张三\n");
        assertEquals(1, t.columnCount());
        assertEquals("", t.header().get(0));
        assertEquals(1, t.rowCount());
        assertEquals("张三", t.cell(0, 0));
    }

    @Test
    void emptyFileYieldsEmptyTable() {
        SampleTable t = SampleReader.read(new byte[0]);
        assertEquals(0, t.rowCount());
        assertEquals(0, t.columnCount());
        assertTrue(t.header().isEmpty());
        assertTrue(t.charsetLabel().contains("UTF-8"));
    }

    @Test
    void utf8SampleRoundTripsChinese() {
        SampleTable t = read("姓名,年龄\n张三,30\n");
        assertEquals("姓名", t.header().get(0));
        assertEquals("张三", t.cell(0, 0));
        assertTrue(t.charsetLabel().contains("UTF-8"));
        assertFalse(t.charsetConfidence().isBlank());
    }

    @Test
    void gb18030SampleIsDetected() throws Exception {
        byte[] bytes = "姓名,年龄\n张三,30\n".getBytes("GB18030");
        SampleTable t = SampleReader.read(bytes);
        assertEquals("GB18030", t.charsetLabel());
        assertEquals("姓名", t.header().get(0));
        assertEquals("张三", t.cell(0, 0));
    }

    @Test
    void columnNamesWithSpacesAndFullWidthCharactersAreVerbatim() {
        SampleTable t = read("患者 姓名,年龄（岁）\n张三,30\n");
        assertEquals("患者 姓名", t.header().get(0));
        assertEquals("年龄（岁）", t.header().get(1));
    }

    @Test
    void emptyValuesArePreserved() {
        SampleTable t = read("a,b,c\n,,\n1,,3\n");
        assertEquals(2, t.rowCount());
        assertEquals("", t.cell(0, 0));
        assertEquals("", t.cell(0, 1));
        assertEquals("", t.cell(0, 2));
        assertEquals("1", t.cell(1, 0));
        assertEquals("", t.cell(1, 1));
        assertEquals("3", t.cell(1, 2));
    }

    @Test
    void duplicatePrimaryKeysAreNotFolded() {
        SampleTable t = read("id,value\n1,甲\n1,乙\n1,甲\n");
        assertEquals(3, t.rowCount());
        assertEquals("甲", t.cell(0, 1));
        assertEquals("乙", t.cell(1, 1));
        assertEquals("甲", t.cell(2, 1));
    }

    @Test
    void tabDelimitedHeaderIsDetectedFromFirstLine() {
        SampleTable t = read("id\tname\n1\t张三\n");
        assertEquals(2, t.columnCount());
        assertEquals("name", t.header().get(1));
        assertEquals("张三", t.cell(0, 1));
    }

    @Test
    void readFromPathUsesSamePipeline() throws Exception {
        Path file = tempDir.resolve("sample.csv");
        Files.writeString(file, "编号,备注\n1,\"甲,乙\"\n", StandardCharsets.UTF_8);
        SampleTable t = SampleReader.read(file);
        assertEquals("编号", t.header().get(0));
        assertEquals("甲,乙", t.cell(0, 1));
    }

    @Test
    void quotedCommaInHeaderDoesNotFlipDelimiterToComma() {
        SampleTable t = read("\"姓名,拼音\"\t年龄\n张三,zhang\t30\n");
        assertEquals(2, t.columnCount());
        assertEquals("姓名,拼音", t.header().get(0));
        assertEquals("年龄", t.header().get(1));
    }
}
