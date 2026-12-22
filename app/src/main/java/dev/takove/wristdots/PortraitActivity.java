package dev.takove.wristdots;

import static dev.takove.wristdots.Pad.*;
import static dev.takove.wristdots.Words.say;

import android.app.KeyguardManager;
import android.content.Intent;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A picture only becomes persistent after approval on the unlocked watch. */
public final class PortraitActivity extends DialActivity implements PairProvider.Receiver {
  private static final ExecutorService worker = Executors.newSingleThreadExecutor();
  private static int lastTicket, lastState;
  private static final int WAIT = 1, SAVED = 2, CANCELED = 3, INVALID = 4;
  private int ticket;
  private boolean started, saving, complete;
  private Portraits.Offer pending;

  static synchronized void status(Bundle bundle) {
    bundle.putInt("portraitTicket", lastTicket);
    bundle.putInt("portraitState", lastState);
  }

  private static synchronized void report(int id, int state) {
    if (state == WAIT || lastTicket == id) {
      lastTicket = id;
      lastState = state;
    }
  }

  int ticket() {
    return ticket;
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    ticket = getIntent().getIntExtra("ticket", 0);
    if (ticket < 0 || ticket > 1 << 30 || (ticket != 0 && state != null)) {
      finish();
      return;
    }
    if (ticket == 0) {
      library();
      return;
    }
    clear(this::cancel);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    caption(say("Receiving picture…", "Recibiendo imagen…"), .4, .77, .28, 16, ICE);
    action(say("Cancel", "Cancelar"), .68, .57, GRAPHITE, this::cancel);
  }

  private boolean ready() {
    return visible
        && !isFinishing()
        && !isDestroyed()
        && hasWindowFocus()
        && !getSystemService(KeyguardManager.class).isDeviceLocked()
        && !CallService.view().active();
  }

  @Override
  public void onWindowFocusChanged(boolean focus) {
    super.onWindowFocusChanged(focus);
    if (!focus || ticket == 0 || started || isFinishing()) return;
    if (!ready()) {
      cancel();
      return;
    }
    started = true;
    report(ticket, WAIT);
    PairProvider.listen(this);
    main.postDelayed(this::cancel, 120000L);
  }

  @Override
  protected void onPause() {
    if (ticket > 0 && !saving && !complete) cancel();
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    main.removeCallbacksAndMessages(null);
    PairProvider.close(this);
    pending = null;
    super.onDestroy();
  }

  private void cancel() {
    if (saving || complete) return;
    PairProvider.close(this);
    pending = null;
    complete = true;
    main.removeCallbacksAndMessages(null);
    if (ticket > 0) report(ticket, CANCELED);
    finish();
  }

  private void error() {
    complete = true;
    pending = null;
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    main.removeCallbacksAndMessages(null);
    if (ticket > 0) report(ticket, INVALID);
    if (visible && !isFinishing()) {
      dialog(
          say("Picture", "Imagen"),
          say(
              "Couldn’t save. Check the file and free space.",
              "No se pudo guardar. Revisa el archivo y el espacio libre."),
          say("Close", "Cerrar"),
          null,
          this::finish);
    }
  }

  void preview(Portraits.Offer offer) {
    if (complete || saving || !ready()) {
      cancel();
      return;
    }
    if (offer == null) {
      error();
      return;
    }
    pending = offer;
    clear(this::cancel);
    boolean personal = offer.index == Portraits.MY;
    String title =
        personal
            ? Portraits.hasMine(this)
                ? say("Replace?", "¿Reemplazar?")
                : say("My picture", "Mi imagen")
            : DotStyle.name(offer.index) + say(" + 5 more", " y 5 más");
    if (offer.frames != null)
      title =
          Portraits.hasMine(this)
              ? say("Replace with pet?", "¿Usar mascota?")
              : say("Animated pet", "Mascota animada");
    label(title, .115, .59, .102, 14, WHITE);
    if (offer.frames != null) {
      PetScene pet = new PetScene(this);
      pet.preview(offer);
      put(pet, .5, .356, .432, .355);
    } else {
      ImageView portrait = new ImageView(this);
      portrait.setImageBitmap(offer.preview);
      portrait.setScaleType(ImageView.ScaleType.FIT_CENTER);
      portrait.setContentDescription(DotStyle.name(offer.index));
      put(portrait, .5, .356, .432, .355);
    }
    String text = offer.name.isEmpty() ? Profile.name() : offer.name;
    if (!offer.language.isEmpty())
      text +=
          " · "
              + ("auto".equals(offer.language)
                  ? "ES + EN"
                  : offer.language.toUpperCase(java.util.Locale.ROOT));
    label(text, .595, .795, .095, 13, SOFT);
    icon("close", say("Cancel", "Cancelar"), .267, GRAPHITE, this::cancel)
        .setFilterTouchesWhenObscured(true);
    TextView yes = line(say("Confirm", "Confirmar"), INK, 14);
    yes.setBackground(pill(LIME));
    yes.setSingleLine(true);
    yes.setAutoSizeTextTypeUniformWithConfiguration(
        10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
    yes.setPadding(dp(6), 0, dp(6), 0);
    yes.setFilterTouchesWhenObscured(true);
    put(yes, .603, .752, .415, .209);
    on(yes, yes.getText().toString(), this::confirm);
  }

  private void confirm() {
    if (saving || complete || pending == null || !ready()) return;
    Portraits.Offer choice = pending;
    pending = null;
    main.removeCallbacksAndMessages(null);
    save(() -> choice.save(getApplicationContext()));
  }

  private interface Write {
    void run() throws Exception;
  }

  private void save(Write work) {
    if (saving || complete || !ready()) return;
    saving = true;
    clear(() -> {});
    caption(say("Saving…", "Guardando…"), .5, .7, .3, 15, ICE);
    worker.execute(
        () -> {
          try {
            work.run();
            if (ticket > 0) report(ticket, SAVED);
            main.post(
                () -> {
                  complete = true;
                  if (ready() && ticket > 0) startActivity(new Intent(this, HomeActivity.class));
                  finish();
                });
          } catch (Exception failure) {
            main.post(this::error);
          }
        });
  }

  private void library() {
    clear(this::finish);
    LinearLayout page = menu(say("Pictures & pets", "Fotos y mascotas"));
    explain(
        page,
        say(
            "To add a picture or pet, use the WearDots picker on your computer. Hold your dot to"
                + " change looks.",
            "Añade fotos o mascotas desde WearDots en tu equipo. Mantén pulsado tu dot para cambiar"
                + " su aspecto."));
    if (Portraits.hasMine(this)) {
      boolean sharing = Portraits.visibleOnFace(this);
      row(
          page,
          sharing
              ? say("Hide on faces", "Ocultar en esferas")
              : say("Show on faces", "Ver en esferas"),
          ICE,
          () -> {
            if (!ready()) return;
            if (sharing) {
              Portraits.shareOnFace(this, false);
              library();
            } else {
              dialog(
                  say("Watch faces", "Esferas"),
                  say(
                      "Faces using Portrait can display and cache this picture.",
                      "Las esferas que usan Retrato podrán mostrar y guardar tu foto."),
                  say("Allow", "Permitir"),
                  () -> {
                    if (ready()) {
                      Portraits.shareOnFace(this, true);
                      library();
                    }
                  },
                  this::library);
            }
          });
      row(page, say("Remove picture", "Quitar imagen"), RED, () -> remove(true));
    }
    if (Portraits.hasDots(this))
      row(page, say("Remove 6 Dots", "Quitar 6 Dots"), RED, () -> remove(false));
    row(page, say("Done", "Listo"), WHITE, this::finish);
  }

  private void remove(boolean mine) {
    dialog(
        mine ? say("My picture", "Mi imagen") : "Dots",
        mine
            ? say("Remove your picture from WearDots?", "¿Quitar tu imagen de WearDots?")
            : say("Remove all six downloaded portraits?", "¿Quitar las seis imágenes descargadas?"),
        say("Remove", "Quitar"),
        () -> save(() -> Portraits.remove(getApplicationContext(), mine)),
        this::library);
  }
}
