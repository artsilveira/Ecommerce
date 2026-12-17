package br.com.casadasmolduras.config;

import java.util.Locale;

final class TaxId {
    private TaxId() {}

    static String format(String value) {
        if (value == null) return null;
        String raw = value.replaceAll("[.\\-/\\s]", "").toUpperCase(Locale.ROOT);
        if (raw.matches("[0-9]{11}") && cpf(raw))
            return raw.substring(0, 3) + "." + raw.substring(3, 6) + "." + raw.substring(6, 9) + "-" + raw.substring(9);
        if (raw.matches("[A-Z0-9]{12}[0-9]{2}") && cnpj(raw))
            return raw.substring(0, 2) + "." + raw.substring(2, 5) + "." + raw.substring(5, 8) + "/"
                    + raw.substring(8, 12) + "-" + raw.substring(12);
        throw new IllegalArgumentException("STORE_DOCUMENT precisa ser um CPF ou CNPJ válido.");
    }

    private static boolean cpf(String digits) {
        if (digits.chars().distinct().count() == 1) return false;
        for (int length = 9; length <= 10; length++) {
            int sum = 0;
            for (int index = 0; index < length; index++) sum += (digits.charAt(index) - '0') * (length + 1 - index);
            int check = sum * 10 % 11 % 10;
            if (check != digits.charAt(length) - '0') return false;
        }
        return true;
    }

    private static boolean cnpj(String value) {
        if (value.chars().distinct().count() == 1) return false;
        for (int length = 12; length <= 13; length++) {
            int sum = 0;
            for (int index = 0; index < length; index++) {
                int weight = (length - 1 - index) % 8 + 2;
                sum += (value.charAt(index) - '0') * weight;
            }
            int rest = sum % 11;
            int check = rest < 2 ? 0 : 11 - rest;
            if (check != value.charAt(length) - '0') return false;
        }
        return true;
    }
}
