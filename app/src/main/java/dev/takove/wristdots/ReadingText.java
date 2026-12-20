package dev.takove.wristdots;

import java.util.*;
import java.util.regex.*;

/** Private ES/EN selection per phrase. The reader also offers a manual override. */
final class ReadingText {
  static final int CHUNK = 170;
  private static final Set<String> ES =
      words(
          "al algo ahora antes buen buenas bien cada como con cuenta cuando de del desde donde el"
              + " en entre es esa ese eso esta estamos este esto fue gracias ha hacer hasta hay"
              + " hola hoy la las le les listo los mañana mensaje mi muy nada o para parte pero por"
              + " puedo puedes que queda quiero reloj respuesta se si sin son sobre solo te tengo"
              + " tienes todo tu tus un una vamos voy ya yo recibido salgo viene hecho feliz nuevo"
              + " lista llegó llego vale tarde noche buenos días noches sal minutos hora favor acá"
              + " sí avísame venir llamar llamado manda envía enviar vemos mil cita caminar camino"
              + " sube baja vuelo dale nos mejor luego soy hace estar salir puerta casa siguiente"
              + " pendiente planes primero tuyo seis más lleves agua lleva ruta habla oye ando aún"
              + " confirma cerrado abierta trabajando leemos hablamos siempre quedan clarísimo"
              + " después instrucciones entiendo también quedamos vas sé salí confirmé saliendo"
              + " perdón llega llegué estoy suave termino llámame comemos tranquilo vuelvo aviso"
              + " pasaron ten espérame dije dicho perfecto claro buenísimo sigue");
  private static final Set<String> EN =
      words(
          "an and are as after am already all any at back be by can check do did done don't file"
              + " for from first get go going good great have hello here hey hi how i i've i'm if"
              + " i'll in is it it's just let last more morning need new not now of on or our"
              + " please ready read reply sent so some that thanks thank the there this time to"
              + " today tomorrow updated want was watch we what when which will with without works"
              + " you your you're call send text message walk walking left let's minutes soon"
              + " tonight evening yes sure sounds perfect fine awesome enjoy lunch bring leave take"
              + " water running little later late meet meeting reminder scheduled wait see try"
              + " right gate boarding outside everything free wrong confirmed finished getting ride"
              + " flight room wonderful got safely that's again can't me we're almost yours could"
              + " would should looking okay near coffee my way trip home heading delayed sunny"
              + " raining weather leaving coming starts train start arriving arrives there's he's"
              + " she's we'll they're it'll cancelled canceled pick run safe out move ahead quick"
              + " landed until next rain pause open close north south west east street address turn"
              + " away booked stop");

  private static Set<String> words(String text) {
    return new HashSet<>(Arrays.asList(text.split(" ")));
  }

  private static final Pattern LINK = Pattern.compile("(?i)(https?://|www\\.)\\S+");
  // Include punctuation in the spoken phrase. Clock times, decimals and
  // URLs are not phrase boundaries. Adjacent same-language phrases coalesce.
  private static final Pattern BREAK =
      Pattern.compile("(?<=[.!?…,:;])\\s+|[\\r\\n]+|\\s+[—–-]\\s+");
  private static final Pattern HAS_WORD = Pattern.compile("[\\p{L}\\p{N}]");
  private static final Pattern WORD = Pattern.compile("\\p{L}+(?:'\\p{L}+)*");
  private static final Pattern ACCENT = Pattern.compile("[ñáéíóúü]");

  static int score(String input) {
    Matcher tokens = WORD.matcher(input.replace('’', '\'').replace('ʼ', '\''));
    int points = (input.indexOf('¿') >= 0 || input.indexOf('¡') >= 0) ? 2 : 0;
    boolean accent = false;
    while (tokens.find()) {
      String original = tokens.group();
      String token = original.toLowerCase(Locale.ROOT);
      if (ES.contains(token)) points++;
      if (EN.contains(token)) points--;
      // Names and loanwords such as café keep their accents in either language.
      // Only use a lower-case accent to break an otherwise neutral vote.
      if (!accent && Character.isLowerCase(original.codePointAt(0)) && ACCENT.matcher(token).find())
        accent = true;
    }
    return points == 0 && accent ? 1 : points;
  }

  static final class Part {
    final String text, lang;
    final int start, end;

    Part(String t, String l, int begin, int finish) {
      text = t;
      lang = l;
      start = begin;
      end = finish;
    }
  }

  private static String clean(String body) {
    // Keep the UTF-16 offsets of the visible bubble, even around links,
    // Markdown, emoji and repeated whitespace. No URL is sent to speech.
    char[] plain = body.toCharArray();
    Matcher links = LINK.matcher(body);
    while (links.find()) Arrays.fill(plain, links.start(), links.end(), ' ');
    for (int i = 0; i < plain.length; i++) {
      char c = plain[i];
      if (c == '\n' || c == '\r') continue;
      if (Character.isISOControl(c)
          || Character.isSpaceChar(c)
          || "*_#~|".indexOf(c) >= 0
          || c == 96) plain[i] = ' ';
    }
    return new String(plain);
  }

  static List<Part> split(String body, String choice) {
    String t = clean(body);
    String fallback = score(t) < 0 ? "en" : "es";
    boolean forced = "en".equals(choice) || "es".equals(choice);
    List<Part> result = new ArrayList<>();
    Matcher breaks = BREAK.matcher(t);
    int from = 0;
    while (from < t.length()) {
      boolean found = breaks.find();
      int stop = found ? breaks.start() : t.length();
      int start = from;
      from = found ? breaks.end() : stop;
      while (start < stop && t.charAt(start) <= ' ') start++;
      while (start < stop && t.charAt(stop - 1) <= ' ') stop--;
      if (start >= stop) continue;
      int value = score(t.substring(start, stop));
      String lang = forced ? choice : value == 0 ? fallback : value > 0 ? "es" : "en";
      while (start < stop) {
        int end = Math.min(start + CHUNK, stop);
        if (end < stop) {
          int gap = t.lastIndexOf(' ', end);
          if (gap > start + CHUNK / 2) end = gap;
          if (Character.isHighSurrogate(t.charAt(end - 1))) end--;
        }
        int finish = end;
        while (finish > start && t.charAt(finish - 1) <= ' ') finish--;
        String segment = t.substring(start, finish).replaceAll(" +", " ");
        if (HAS_WORD.matcher(segment).find()) {
          Part prev = result.isEmpty() ? null : result.get(result.size() - 1);
          if (prev != null
              && prev.lang.equals(lang)
              && prev.text.length() + segment.length() + 1 <= CHUNK)
            result.set(
                result.size() - 1, new Part(prev.text + " " + segment, lang, prev.start, finish));
          else result.add(new Part(segment, lang, start, finish));
          fallback = lang;
        }
        start = end;
        while (start < stop && t.charAt(start) <= ' ') start++;
      }
    }
    return result;
  }
}
