package br.com.casadasmolduras.model;

public final class Texts {
    private Texts() {}

    public static String line(String value, int max) {
        if (value == null) throw new IllegalArgumentException("Texto obrigatório.");
        String text = value.strip();
        if (text.isEmpty()
                || text.length() > max
                || text.codePoints().anyMatch(c -> Character.isISOControl(c) || (c >= 0xD800 && c <= 0xDFFF)))
            throw new IllegalArgumentException("Texto inválido.");
        return text;
    }

    public static String block(String value, int max) {
        if (value == null) throw new IllegalArgumentException("Texto obrigatório.");
        String text = value.replace("\r\n", "\n").strip();
        if (text.isEmpty()
                || text.length() > max
                || text.codePoints()
                        .anyMatch(c -> (Character.isISOControl(c) && c != '\n') || (c >= 0xD800 && c <= 0xDFFF)))
            throw new IllegalArgumentException("Texto inválido.");
        return text;
    }
}
