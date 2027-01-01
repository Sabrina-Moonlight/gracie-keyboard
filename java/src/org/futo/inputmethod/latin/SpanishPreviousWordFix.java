package org.futo.inputmethod.latin;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fixes a Spanish word that can only be judged once the next one has been typed. */
public final class SpanishPreviousWordFix {
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final String END = "(?=[ .,;:?!]$)";

    // "a hecho" -> "ha hecho"
    private static final Pattern HA = Pattern.compile(
            "(?:(?:^|[.,?!\u00bf\u00a1\n])[ ]*|(?<![\\p{L}\\p{N}])"
            + "(?:\u00e9l|ella|usted|no|me|te|se|le|lo|la|nos|ya|qui\u00e9n|quien) +)"
            + "(a)(?= +"
            + "(hecho|ido|sido|estado|visto|dicho|llegado|venido|podido|salido|"
            + "querido|sabido|tenido|puesto|vuelto|escrito|le\u00eddo|o\u00eddo|"
            + "comido|bebido|corrido|hablado|pensado|trabajado|estudiado|"
            + "comprado|vendido|abierto|cerrado|empezado|terminado|acabado|"
            + "conocido|encontrado|perdido|ganado|jugado|cantado|bailado|"
            + "vivido|muerto|nacido|crecido|dormido|despertado|levantado|"
            + "sentado|caminado|corrido|conducido|tra\u00eddo|llevado|"
            + "dado|tomado|hecho|decidido|intentado|logrado)"
            + END + ")", FLAGS);

    // "a sido" etc. already in HA list

    // "no se" -> "no s\u00e9"
    private static final Pattern NO_SE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])no +(se)(?=[.,;:?!]$|(?: +(?:si|qu[e\u00e9]|c[o\u00f3]mo"
            + "|d[o\u00f3]nde|ad[o\u00f3]nde|cu[a\u00e1]ndo|cu[a\u00e1]nt[oa]s?|cu[a\u00e1]l(?:es)?"
            + "|qui[e\u00e9]n(?:es)?|por +qu[e\u00e9]|nada|bien|ni|mucho|yo|t\u00fa|usted|"
            + "si|porque|porqu\u00e9|a\u00fan|todav\u00eda))" + END + ")", FLAGS);
    private static final Pattern LO_SE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])lo +(se)" + END, FLAGS);

    // "haber si" -> "a ver si"
    private static final Pattern A_VER = Pattern.compile(
            "(?:^|[.,?!\u00bf\u00a1\n])[ ]*(haber)(?= +si" + END + ")", FLAGS);

    // "alo mejor" -> "a lo mejor"
    private static final Pattern A_LO = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(alo)(?= +mejor" + END + ")", FLAGS);

    // "sino quieres" -> "si no quieres"
    private static final Pattern SI_NO = Pattern.compile(
            "(?:^|[.?!\\u00bf\\u00a1\\n])[ ]*(sino)(?= +(?:puedes|puedo|quieres|quiero|vienes|vienen"
            + "|vas|llegas|tienes|sabes|hay|es|son|est\u00e1|est\u00e1s|estoy|estamos)"
            + "[ .,;:?!]$)", FLAGS);

    // "mas" (without accent) before contrast -> "m\u00e1s" is hard; fix "mas bien" -> "m\u00e1s bien"
    private static final Pattern MAS_BIEN = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(mas)(?= +bien" + END + ")", FLAGS);

    // "porque" vs "por qu\u00e9": "por que" alone before ? often "por qu\u00e9"
    private static final Pattern POR_QUE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(por +que)(?=\\?$)", FLAGS);

    // "tambien" -> "tambi\u00e9n", "asi" -> "as\u00ed", "despues" -> "despu\u00e9s", etc.
    private static final Pattern ACCENT_WORD = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(tambien|asi|despues|ademas|aqui|alli|solo|unico|ultimo|"
            + "facil|dificil|rapido|numero|telefono|pagina|musica|area|linea|periodo|"
            + "exito|image|n|anonimo|publico|practico|teorico|historico|politico|"
            + "economico|medico|basico|clasico|romantico|automatico|"
            + "manana|"
            + "corazon|razon|cancion|leccion|direccion|atencion|accion|"
            + "condicion|situacion|informacion|educacion|nacion|estacion|"
            + "camion|avion|reunion|opinion|decision|version|television|"
            + "region|solucion|funcion|produccion|proteccion|seleccion|"
            + "comprension|extension|intencion|mencion|posicion|relacion|"
            + "tradicion|variacion|comunicacion|organizacion|"
            + "jovenes|imagenes|examenes|origenes|volumenes|"
            + "arbol|azucar|caracter|especimen|regimen|"
            + "interes|reves|traves|"
            + "despues|antes|"
            + "como|cuando|donde|adonde|quien|cual|cuanto|"  // only with ?
            + "que)" + END, FLAGS);

    // Accent map for common words (no tildes forced on que/como unless question handled elsewhere)
    private static String accentFix(final String lower) {
        switch (lower) {
            case "tambien": return "tambi\u00e9n";
            case "asi": return "as\u00ed";
            case "despues": return "despu\u00e9s";
            case "ademas": return "adem\u00e1s";
            case "aqui": return "aqu\u00ed";
            case "alli": return "all\u00ed";
            case "facil": return "f\u00e1cil";
            case "dificil": return "dif\u00edcil";
            case "rapido": return "r\u00e1pido";
            case "musica": return "m\u00fasica";
            case "area": return "\u00e1rea";
            case "linea": return "l\u00ednea";
            case "exito": return "\u00e9xito";
            case "anonimo": return "an\u00f3nimo";
            case "teorico": return "te\u00f3rico";
            case "historico": return "hist\u00f3rico";
            case "politico": return "pol\u00edtico";
            case "economico": return "econ\u00f3mico";
            case "basico": return "b\u00e1sico";
            case "clasico": return "cl\u00e1sico";
            case "romantico": return "rom\u00e1ntico";
            case "automatico": return "autom\u00e1tico";
            case "corazon": return "coraz\u00f3n";
            case "razon": return "raz\u00f3n";
            case "cancion": return "canci\u00f3n";
            case "leccion": return "lecci\u00f3n";
            case "direccion": return "direcci\u00f3n";
            case "atencion": return "atenci\u00f3n";
            case "accion": return "acci\u00f3n";
            case "condicion": return "condici\u00f3n";
            case "situacion": return "situaci\u00f3n";
            case "informacion": return "informaci\u00f3n";
            case "educacion": return "educaci\u00f3n";
            case "nacion": return "naci\u00f3n";
            case "estacion": return "estaci\u00f3n";
            case "camion": return "cami\u00f3n";
            case "avion": return "avi\u00f3n";
            case "reunion": return "reuni\u00f3n";
            case "opinion": return "opini\u00f3n";
            case "decision": return "decisi\u00f3n";
            case "version": return "versi\u00f3n";
            case "television": return "televisi\u00f3n";
            case "region": return "regi\u00f3n";
            case "solucion": return "soluci\u00f3n";
            case "funcion": return "funci\u00f3n";
            case "produccion": return "producci\u00f3n";
            case "proteccion": return "protecci\u00f3n";
            case "seleccion": return "selecci\u00f3n";
            case "comprension": return "comprensi\u00f3n";
            case "extension": return "extensi\u00f3n";
            case "intencion": return "intenci\u00f3n";
            case "mencion": return "menci\u00f3n";
            case "posicion": return "posici\u00f3n";
            case "relacion": return "relaci\u00f3n";
            case "tradicion": return "tradici\u00f3n";
            case "variacion": return "variaci\u00f3n";
            case "comunicacion": return "comunicaci\u00f3n";
            case "organizacion": return "organizaci\u00f3n";
            case "jovenes": return "j\u00f3venes";
            case "imagenes": return "im\u00e1genes";
            case "examenes": return "ex\u00e1menes";
            case "origenes": return "or\u00edgenes";
            case "volumenes": return "vol\u00famenes";
            case "arbol": return "\u00e1rbol";
            case "azucar": return "az\u00facar";
            case "caracter": return "car\u00e1cter";
            case "especimen": return "esp\u00e9cimen";
            case "regimen": return "r\u00e9gimen";
            case "interes": return "inter\u00e9s";
            case "reves": return "rev\u00e9s";
            case "traves": return "trav\u00e9s";
            case "manana": return "ma\u00f1ana";
            default: return null;
        }
    }

    // Question words without accent before ? -> with accent
    private static final Pattern Q_WORD = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(que|como|cuando|donde|adonde|quien|quienes|cual|cuales|"
            + "cuanto|cuanta|cuantos|cuantas)(?= *\\?$)", FLAGS);

    private static String qAccent(final String lower) {
        switch (lower) {
            case "que": return "qu\u00e9";
            case "como": return "c\u00f3mo";
            case "cuando": return "cu\u00e1ndo";
            case "donde": return "d\u00f3nde";
            case "adonde": return "ad\u00f3nde";
            case "quien": return "qui\u00e9n";
            case "quienes": return "qui\u00e9nes";
            case "cual": return "cu\u00e1l";
            case "cuales": return "cu\u00e1les";
            case "cuanto": return "cu\u00e1nto";
            case "cuanta": return "cu\u00e1nta";
            case "cuantos": return "cu\u00e1ntos";
            case "cuantas": return "cu\u00e1ntas";
            default: return null;
        }
    }

    // "de de" etc.
    private static final Pattern REPEATED = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(de|en|con|del|el|los|las|por|a|un|una|al)( +\\1)" + END, FLAGS);

    // EL and LA use only nouns that cannot be read as a verb ("\u00e9l pregunta", "yo la trabajo").
    private static final String FEMININE = "cosa|vez|persona|pel\u00edcula|hora|semana|noche|mesa"
            + "|cama|foto|puerta|ventana|calle|ciudad|canci\u00f3n|raz\u00f3n|idea|respuesta"
            + "|vida|escuela|fiesta|playa|comida|bebida|llamada";
    private static final String MASCULINE =
            "d\u00eda|mapa|problema|sistema|idioma|celular|tel\u00e9fono|perro";
    private static final Pattern UN = article("un", FEMININE + "|casa|pregunta|carta|tienda|tarde"
            + "|familia|amiga|hermana|madre|mujer|ni\u00f1a|historia|memoria|palabra|frase|duda"
            + "|verdad|mentira");
    private static final Pattern EL = article("el", FEMININE);
    private static final Pattern UNA = article("una", MASCULINE + "|libro|carro|mensaje|trabajo"
            + "|hombre|tiempo|momento|lugar|pa\u00eds|mundo|grupo|equipo|partido|gobierno|pueblo");
    private static final Pattern LA = article("la", MASCULINE);

    private static Pattern article(final String article, final String nouns) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])(" + article + ")(?= +(?-i:" + nouns + ")"
                + "[ .,;:?!]$)", FLAGS);
    }

    // "voy ha salir" -> "voy a salir"
    private static final Pattern IR_A = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:voy|vas|va|vamos|van|iba|ibas|iban) +(ha)"
            + "(?= +\\p{L}*(?:ar|er|ir)(?:me|te|se|lo|la|le|nos|los|las|les)?" + END + ")", FLAGS);

    // "ha ver" -> "a ver"
    private static final Pattern HA_VER = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(ha)(?= +ver" + END + ")", FLAGS);

    // "he echo" -> "he hecho"
    private static final Pattern HECHO = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:he|has|ha|hemos|han|hab[i\u00ed]a[ns]?|haber) +(echo)" + END,
            FLAGS);

    // "mas o menos" -> "m\u00e1s o menos"
    private static final Pattern MAS_O_MENOS = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(mas)(?= +o +menos" + END + ")", FLAGS);

    // The corrector may accent "esta" before the next word shows it was not the verb:
    // "no est\u00e1 vez" -> "no esta vez", "ya est\u00e1s veces" -> "ya estas veces"
    private static final Pattern ESTA_VEZ = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(est\u00e1)(?= +(?:vez|semana)" + END + ")", FLAGS);
    private static final Pattern ESTAS_VECES = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(est\u00e1s)(?= +veces" + END + ")", FLAGS);

    // A question word inside a longer question: "como estas?", "por que no vienes?".
    // Only in expressions where the accent is not in doubt.
    private static final Pattern IN_QUESTION = Pattern.compile(
            "(?:^|[.?!,\\n\u00bf\u00a1])[ ]*(?:(?:hola|oye|hey|bueno|y|pero|o|entonces) +)*"
            + "(?:(?:a|de|en|por|con|para) +)?"
            + "((?<=(?<!\\p{L})por {1,3})que(?!\\p{L})"
            + "|que(?= +(?:tal|haces|hago|onda|pas[o\u00f3]|hora|quieres|dices|es)(?!\\p{L}))"
            + "|como(?= +(?:est[a\u00e1]s?|te llamas|te va|se llama|vas?|andas|sigues"
            + "|amaneciste)(?!\\p{L}))"
            + "|donde(?= +(?:est[a\u00e1]s?|andas|vas|vives|queda)(?!\\p{L}))"
            + "|cuando(?=(?: +(?:vienes|llegas|vuelves|sales|vas)| +es +(?:tu|el|la) [^.?!\n]*)? *\\?)"
            + "|cuanto(?= +(?:cuestan?|es|valen?)(?!\\p{L}))"
            + "|quien(?= +(?:es|eres)(?!\\p{L}))"
            + "|cual(?= +es(?!\\p{L})))"
            + "[^.?!\n]*\\?$", FLAGS);

    // "c\u00f3mo estas?" -> "c\u00f3mo est\u00e1s?", but not "como estas cosas?"
    private static final Pattern ESTAS = Pattern.compile("^ +(estas)(?= *[?,])", FLAGS);

    private SpanishPreviousWordFix() {}

    /** @return the corrected text, or null if there is nothing to correct. */
    public static String fix(final String before) {
        final String result = firstFix(before);
        if (result == null) return null;
        int from = 0;
        while (from < before.length() && from < result.length()
                && before.charAt(from) == result.charAt(from)) from++;
        // Links, addresses, hashtags and commands stay as typed.
        while (from > 0 && !Character.isWhitespace(before.charAt(from - 1))) from--;
        int to = from;
        while (to < before.length() && !Character.isWhitespace(before.charAt(to))) to++;
        final String token = before.substring(from, to);
        return token.contains("://") || token.contains("@") || token.contains("www.")
                || token.startsWith("#") || token.startsWith("/") ? null : result;
    }

    private static String firstFix(final String before) {
        String result = fixQuestion(before);
        if (result == null) result = replace(ESTA_VEZ, before, "esta");
        if (result == null) result = replace(ESTAS_VECES, before, "estas");
        if (result == null) result = replace(IR_A, before, "a");
        if (result == null) result = replace(HA_VER, before, "a");
        if (result == null) result = replace(HECHO, before, "hecho");
        if (result == null) result = replace(MAS_O_MENOS, before, "m\u00e1s");
        if (result == null) result = replace(HA, before, "ha");
        if (result == null) result = replace(NO_SE, before, "s\u00e9");
        if (result == null) result = replace(LO_SE, before, "s\u00e9");
        if (result == null) result = replace(A_VER, before, "a ver");
        if (result == null) result = replace(A_LO, before, "a lo");
        if (result == null) result = replace(SI_NO, before, "si no");
        if (result == null) result = replace(MAS_BIEN, before, "m\u00e1s");
        if (result == null) result = replace(POR_QUE, before, "por qu\u00e9");
        if (result == null) result = fixQWord(before);
        if (result == null) result = fixAccentWord(before);
        if (result == null) result = replace(UN, before, "una");
        if (result == null) result = replace(EL, before, "la");
        if (result == null) result = replace(UNA, before, "un");
        if (result == null) result = replace(LA, before, "el");
        if (result == null) result = removeRepeated(before);
        return result;
    }

    private static String fixQuestion(final String text) {
        final Matcher m = IN_QUESTION.matcher(text);
        if (!m.find()) return null;
        final String typed = m.group(1);
        final String lower = typed.toLowerCase();
        final String fixed = qAccent(lower);
        if (fixed == null) return null;
        String rest = text.substring(m.end(1));
        if (lower.equals("como") || lower.equals("donde")) {
            final Matcher estas = ESTAS.matcher(rest);
            if (estas.find()) {
                rest = rest.substring(0, estas.start(1))
                        + matchCase(estas.group(1), "est\u00e1s")
                        + rest.substring(estas.end(1));
            }
        }
        return text.substring(0, m.start(1)) + matchCase(typed, fixed) + rest;
    }

    private static String matchCase(final String typed, final String fixed) {
        if (typed.length() > 1 && typed.equals(typed.toUpperCase())) return fixed.toUpperCase();
        return Character.isUpperCase(typed.charAt(0))
                ? Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1) : fixed;
    }

    private static String fixQWord(final String text) {
        final Matcher m = Q_WORD.matcher(text);
        if (!m.find()) return null;
        final String typed = m.group(1);
        final String fixed = qAccent(typed.toLowerCase());
        if (fixed == null) return null;
        final String word = typed.equals(typed.toUpperCase()) && typed.length() > 1
                ? fixed.toUpperCase()
                : Character.isUpperCase(typed.charAt(0))
                ? Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1) : fixed;
        return text.substring(0, m.start(1)) + word + text.substring(m.end(1));
    }

    private static String fixAccentWord(final String text) {
        final Matcher m = ACCENT_WORD.matcher(text);
        if (!m.find()) return null;
        final String typed = m.group(1);
        final String lower = typed.toLowerCase();
        // Skip ambiguous: "solo", "que", "como", "cuando", "donde", "quien", "cual", "cuanto"
        // without question mark (Q_WORD handles those).
        if (lower.equals("solo") || lower.equals("unico") || lower.equals("ultimo")
                || lower.equals("que") || lower.equals("como") || lower.equals("cuando")
                || lower.equals("donde") || lower.equals("adonde") || lower.equals("quien")
                || lower.equals("cual") || lower.equals("cuanto") || lower.equals("antes")
                || lower.equals("image") || lower.equals("n")) {
            return null;
        }
        final String fixed = accentFix(lower);
        if (fixed == null) return null;
        final String word = typed.equals(typed.toUpperCase()) && typed.length() > 1
                ? fixed.toUpperCase()
                : Character.isUpperCase(typed.charAt(0))
                ? Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1) : fixed;
        return text.substring(0, m.start(1)) + word + text.substring(m.end(1));
    }

    private static String removeRepeated(final String text) {
        final Matcher m = REPEATED.matcher(text);
        if (!m.find()) return null;
        return text.substring(0, m.end(1)) + text.substring(m.end(2));
    }

    private static String replace(final Pattern pattern, final String text, final String fixed) {
        final Matcher m = pattern.matcher(text);
        if (!m.find()) return null;
        final String typed = m.group(1);
        final String word = typed.length() > 1 && typed.equals(typed.toUpperCase())
                ? fixed.toUpperCase() : Character.isUpperCase(typed.charAt(0))
                ? Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1) : fixed;
        return text.substring(0, m.start(1)) + word + text.substring(m.end(1));
    }
}
