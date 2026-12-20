package dev.takove.wristdots;

import java.util.*;

class ReadCases {
  static void ck(boolean v) {
    if (!v) throw new AssertionError();
  }

  static void mix(String text, String tags) {
    var parts = ReadingText.split(text, "auto");
    String order = String.join(" ", parts.stream().map(p -> p.lang).toArray(String[]::new));
    if (!order.equals(tags)) throw new AssertionError(text + " got " + order);
    int previous = 0;
    for (var part : parts) {
      ck(part.start >= previous && part.end > part.start && part.end <= text.length());
      ck(
          !Character.isLowSurrogate(text.charAt(part.start))
              && !Character.isHighSurrogate(text.charAt(part.end - 1)));
      ck(!part.text.contains("https://") && !part.text.contains("www."));
      previous = part.end;
    }
  }

  public static void main(String[] args) {
    for (String s :
        new String[] {
          "Hoy sale a las 6:20.",
          "¿Cómo te fue hoy?",
          "Voy a buscarlo aquí.",
          "Listo",
          "Mensaje recibido.",
          "Gracias por tu ayuda."
        }) ck(ReadingText.split(s, "auto").get(0).lang.equals("es"));
    for (String s :
        new String[] {
          "Your ride is here",
          "I've sent it.",
          "The watch is ready.",
          "Thanks",
          "Good morning!",
          "We have a meeting tomorrow."
        }) ck(ReadingText.split(s, "auto").get(0).lang.equals("en"));
    var parts =
        ReadingText.split(
            "Your watch is ready. ¿Te quedó tiempo? https://example.com/test", "auto");
    ck(
        parts.size() == 2
            && parts.get(0).lang.equals("en")
            && parts.get(1).lang.equals("es")
            && !parts.get(1).text.contains("example"));
    ck(ReadingText.split("Hello. Gracias.", "es").size() == 1);
    ck(ReadingText.split("https://example.com/secret", "auto").size() == 0);
    for (var p : ReadingText.split(("a".repeat(289) + "🔥").repeat(12), "auto"))
      ck(p.text.length() <= 270 && !Character.isHighSurrogate(p.text.charAt(p.text.length() - 1)));
    mix("Ya llegué, can you call me?", "es en");
    mix("We can walk, ¿te queda bien?", "en es");
    mix("Tu vuelo sale a las 6:40 — boarding starts at 6:10.", "es en");
    mix("Listo: the watch is ready.", "es en");
    mix("**Hola**,   I’ll send it now. Gracias.", "es en es");
    mix("Mañana a las 7:30, lleva agua.", "es");
    mix("Gracias, Alex. Your watch is ready.", "es en");
    mix("Your ride is here! www.example.org/solo\n¡Sal ahora!", "en es");
    mix("I'll be there at 7:03; nos vemos luego.", "en es");
    mix("Iʼve got the update. ¡Gracias!", "en es");
    mix("Ya está, thanks!", "es en");
    mix("🌤️ **Lleva agua**. See you at 7.", "es en");
    mix("No puedo hoy, can we do tomorrow?", "es en");
    mix("Thank you, see you tonight.", "en");
    mix("I’m in Medellín.", "en");
    mix("Meet me in Bogotá.", "en");
    mix("Thanks, José!", "en");
    mix("Flight to Bogotá at 7.", "en");
    mix("Gracias por el café, I’ll grab the next one.", "es en");
    mix("Coffee at Café León?", "en");
    mix("You’re meeting Nicolás at 8:30.", "en");
    mix("Café con María a las 4.", "es");
    mix("Yes, I’ll bring café con leche.", "en");
    mix("Ya voy, I’m in Bogotá.", "es en");
    mix("I’m in Medellín. ¿Nos vemos?", "en es");
    mix("Sure. ¿Necesitas algo? I’m close.", "en es en");
    mix("Sí, está confirmado.", "es");
    mix("Nos vemos. Your flight to Bogotá is delayed.", "es en");
    var footer =
        ReadingText.split("**Hola**. https://example.org/private 🌕\nCan you call me?", "auto");
    ck(footer.get(0).start == 2 && footer.get(1).text.equals("Can you call me?"));
    for (var p : ReadingText.split("Hello. Gracias. Are you ready?", "es")) ck(p.lang.equals("es"));
    for (var p : ReadingText.split("Listo, is it working?", "en")) ck(p.lang.equals("en"));
    System.out.println(
        "Bilingual reading passed. Phrase changes, formatting, visible offsets, manual EN/ES, links"
            + " and Unicode.");
  }
}
