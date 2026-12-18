package it.manage.orders.utility;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DltPayloadUtilsTest {

    @Test
    void shouldEncodeBinaryContentWithoutLoss() {
        byte[] content = {0, 1, -1, -128, 127, '{'};

        String encoded = DltPayloadUtils.toBase64(content);

        assertThat(encoded).startsWith(DltPayloadUtils.BASE64_PREFIX);
        assertThat(Base64.getDecoder().decode(encoded.substring(DltPayloadUtils.BASE64_PREFIX.length())))
                .isEqualTo(content);
    }

    @Test
    void shouldTruncateOnlyWhenLongerThanTheLimit() {
        assertThat(DltPayloadUtils.truncate(null, 3)).isNull();
        assertThat(DltPayloadUtils.truncate("abc", 3)).isEqualTo("abc");
        assertThat(DltPayloadUtils.truncate("abcd", 3)).isEqualTo("abc");
    }

    @Test
    void shouldStripControlCharactersButKeepWhitespace() {
        assertThat(DltPayloadUtils.sanitizePersistableText("a\u0000b\u0007\tc\r\nd")).isEqualTo("ab\tc\r\nd");
    }

    @Test
    void shouldRecoverDoubleEncodedJson() {
        assertThat(DltPayloadUtils.unescapeIfDoubleEncoded("\"{\\\"username\\\":\\\"mario\\\"}\""))
                .isEqualTo("{\"username\":\"mario\"}");
    }

    @Test
    void shouldLeaveValidJsonWithQuotesAndBackslashesUnchanged() {
        String json = "{\"status\":\"a \\\"b\\\" c\",\"path\":\"c:\\\\tmp\",\"nested\":\"{\\\"x\\\":1}\"}";

        assertThat(DltPayloadUtils.unescapeIfDoubleEncoded(json)).isEqualTo(json);
    }

    @Test
    void shouldRemoveExactlyOneLevelOfEncoding() throws JsonProcessingException {
        var mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(Map.of("status", "a \"b\" c:\\tmp", "nested", "{\"x\":\"y\"}"));

        assertThat(DltPayloadUtils.unescapeIfDoubleEncoded(mapper.writeValueAsString(json))).isEqualTo(json);
    }

    @Test
    void shouldNotSplitASurrogatePairWhenTruncating() {
        assertThat(DltPayloadUtils.truncate("ab\uD83D\uDE00", 3)).isEqualTo("ab");
    }
}
