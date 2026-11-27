package com.dylanvillacorta.lectoryape;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Utilidad compartida entre el script de Gradle y las pruebas unitarias para
 * validar y convertir el archivo VERSION (X.Y.Z) a versionName y versionCode.
 */
public final class VersionParser {

    private static final Pattern SEMVER_PATTERN = Pattern.compile("^(\\d+)\\.(\\d+)\\.(\\d+)$");
    private static final int MAX_MAJOR = 214748;

    private VersionParser() {
    }

    public static String parseVersionName(String versionText) {
        if (versionText == null) {
            throw new IllegalArgumentException(
                "Formato de VERSION invalido: null. Se esperaba X.Y.Z (ejemplo: 0.1.0)."
            );
        }
        String trimmed = versionText.trim();
        Matcher matcher = SEMVER_PATTERN.matcher(trimmed);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(
                "Formato de VERSION invalido: '" + trimmed + "'. Se esperaba X.Y.Z (ejemplo: 0.1.0)."
            );
        }
        parseComponent(matcher.group(1), "major", 0, MAX_MAJOR, trimmed);
        parseComponent(matcher.group(2), "minor", 0, 99, trimmed);
        parseComponent(matcher.group(3), "patch", 0, 99, trimmed);
        return trimmed;
    }

    public static int parseVersionCode(String versionText) {
        String versionName = parseVersionName(versionText);
        Matcher matcher = SEMVER_PATTERN.matcher(versionName);
        if (!matcher.matches()) {
            throw new IllegalStateException("Invariante de formato rota para: " + versionName);
        }
        int major = parseComponent(matcher.group(1), "major", 0, MAX_MAJOR, versionName);
        int minor = parseComponent(matcher.group(2), "minor", 0, 99, versionName);
        int patch = parseComponent(matcher.group(3), "patch", 0, 99, versionName);
        return major * 10000 + minor * 100 + patch;
    }

    private static int parseComponent(
        String raw,
        String name,
        int min,
        int max,
        String fullVersion
    ) {
        final int value;
        try {
            value = Integer.parseInt(raw);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(
                "Componente " + name + " fuera de rango en VERSION '" + fullVersion +
                    "'. Se esperaba un entero entre " + min + " y " + max + ".",
                ex
            );
        }
        if (value < min || value > max) {
            throw new IllegalArgumentException(
                "Componente " + name + " fuera de rango en VERSION '" + fullVersion +
                    "': " + value + ". Se esperaba entre " + min + " y " + max + "."
            );
        }
        return value;
    }
}
