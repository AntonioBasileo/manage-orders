package it.manage.orders.utility;

import lombok.NoArgsConstructor;

import java.util.Base64;

/**
 * Utility per normalizzare i payload DLT prima della persistenza e del riprocessamento.
 */
@NoArgsConstructor
public final class DltPayloadUtils {

    /** Prefisso dei payload illeggibili, salvati in Base64 per poterne recuperare i byte originali. */
    public static final String BASE64_PREFIX = "base64:";

    /**
     * Codifica un contenuto binario in Base64, senza perdita di informazione.
     */
    public static String toBase64(byte[] content) {
        return BASE64_PREFIX + Base64.getEncoder().encodeToString(content);
    }

    /**
     * Tronca un testo diagnostico alla dimensione della colonna che lo deve contenere.
     */
    public static String truncate(String input, int maxLength) {
        if (input == null || input.length() <= maxLength) {
            return input;
        }

        // non spezzare una coppia surrogata: il carattere isolato non sarebbe persistibile
        int end = maxLength > 0 && Character.isHighSurrogate(input.charAt(maxLength - 1)) ? maxLength - 1 : maxLength;
        return input.substring(0, end);
    }

    /**
     * Rimuove byte NUL e caratteri di controllo non compatibili con colonne testuali UTF-8.
     */
    public static String sanitizePersistableText(String input) {
        if (input == null) {
            return null;
        }

        return input.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "");
    }

    /**
     * Estrae la prima porzione JSON object da una stringa rumorosa (es. prefisso/suffisso binario).
     */
    public static String extractJsonObjectCandidate(String input) {
        if (input == null) {
            return null;
        }

        int start = input.indexOf('{');
        int end = input.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return input.substring(start, end + 1);
        }

        return input;
    }

    /**
     * Applica sanitizzazione e tentativo di estrazione del JSON utile al reprocessing.
     */
    public static String normalizeDltPayload(String payload) {
        return extractJsonObjectCandidate(sanitizePersistableText(payload));
    }

    /**
     * Corregge il JSON double-escaped (es. {@code {\"campo\":\"valore\"}}) prodotto
     * da una serializzazione errata via {@code ObjectMapper.writeValueAsString(String)}.
     * Il payload è considerato tale solo se il primo nome di campo è preceduto da {@code \"}: in quel caso
     * viene rimosso un livello di escape, con gli eventuali apici esterni. Un JSON corretto resta
     * invariato, anche se contiene virgolette nei valori.
     */
    public static String unescapeIfDoubleEncoded(String input) {
        if (input == null) {
            return null;
        }

        String trimmed = input.trim();
        int brace = trimmed.indexOf('{');
        if (brace < 0 || !trimmed.substring(brace + 1).stripLeading().startsWith("\\\"")) {
            return trimmed;
        }

        // Rimuove eventuali apici esterni prodotti dalla doppia serializzazione
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }

        // un solo passaggio, così gli escape annidati conservano il proprio livello
        return trimmed.replaceAll("\\\\([\"\\\\/])", "$1");
    }
}
