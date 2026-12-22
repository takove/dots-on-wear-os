package dev.takove.wristdots;

import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.RemoteException;
import androidx.wear.watchface.complications.data.*;
import androidx.wear.watchface.complications.datasource.*;

/** Tap-only data. Watch faces do not fetch messages, use Wi-Fi or open the microphone. */
public abstract class Shortcut extends ComplicationDataSourceService {
  public static final class Chat extends Shortcut {
    public Chat() {
      super(1, "Chat", R.drawable.ic_chat);
    }
  }

  public static final class Dictate extends Shortcut {
    public Dictate() {
      super(2, Words.say("Voice", "Voz"), R.drawable.ic_mic);
    }
  }

  public static final class Call extends Shortcut {
    public Call() {
      super(3, Words.say("Call", "Llamar"), R.drawable.ic_phone);
    }
  }

  private final int which, icon;
  private final String name;

  Shortcut(int which, String name, int icon) {
    this.which = which;
    this.name = name;
    this.icon = icon;
  }

  private PlainComplicationText plain(String s) {
    return new PlainComplicationText.Builder(s).build();
  }

  private ComplicationData make(ComplicationType type, boolean preview) {
    PendingIntent open = null;
    if (!preview) {
      Intent intent =
          new Intent(
                  this,
                  which == 3
                      ? WatchActivity.class
                      : WatchChannel.installed(this) || MacLink.paired(this)
                          ? ChatActivity.class
                          : WristActivity.class)
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
              .putExtra("voice", which == 2)
              .putExtra("record", which == 2);
      open =
          PendingIntent.getActivity(
              this,
              which,
              intent,
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
    MonochromaticImage image =
        new MonochromaticImage.Builder(Icon.createWithResource(this, icon)).build();
    int choice = preview ? 0 : DotStyle.current(this);
    Icon picture =
        which == 1 && choice != Portraits.MY
            ? (choice < DotStyle.ART.length
                ? Icon.createWithResource(this, DotStyle.compact(choice))
                : Icon.createWithBitmap(DotStyle.bitmap(this, DotStyle.compact(choice))))
            : Icon.createWithResource(this, icon);
    SmallImage pet = new SmallImage.Builder(picture, SmallImageType.ICON).build();
    PlainComplicationText label = plain("WearDots · " + name);
    switch (type) {
      case SHORT_TEXT:
        return new ShortTextComplicationData.Builder(plain(name), label)
            .setMonochromaticImage(image)
            .setTapAction(open)
            .build();
      case MONOCHROMATIC_IMAGE:
        return new MonochromaticImageComplicationData.Builder(image, label)
            .setTapAction(open)
            .build();
      case SMALL_IMAGE:
        return new SmallImageComplicationData.Builder(pet, label).setTapAction(open).build();
      case LONG_TEXT:
        return new LongTextComplicationData.Builder(label, label)
            .setMonochromaticImage(image)
            .setTapAction(open)
            .build();
      default:
        return null;
    }
  }

  @Override
  public ComplicationData getPreviewData(ComplicationType type) {
    return make(type, true);
  }

  @Override
  public void onComplicationRequest(
      ComplicationRequest request, ComplicationRequestListener listener) {
    try {
      listener.onComplicationData(make(request.getComplicationType(), false));
    } catch (RemoteException ignored) {
    }
  }
}
