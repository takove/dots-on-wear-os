package dev.takove.wristdots;

import android.app.PendingIntent;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.Icon;
import android.os.RemoteException;
import androidx.wear.watchface.complications.data.*;
import androidx.wear.watchface.complications.datasource.*;

/**
 * An event-driven photo source. Never place a personal image in previews or share it by default.
 */
public final class PortraitComplication extends ComplicationDataSourceService {
  static void refresh(Context c) {
    for (Class<?> type : new Class<?>[] {PortraitComplication.class, Shortcut.Chat.class}) {
      try {
        ComplicationDataSourceUpdateRequester.create(c, new ComponentName(c, type))
            .requestUpdateAll();
      } catch (RuntimeException ignored) {
        // Faces are optional and a given watch might not have a complication host.
      }
    }
  }

  static int choice(Context c, boolean preview) {
    if (preview) return 0;
    int current = DotStyle.current(c);
    return current != Portraits.MY || Portraits.visibleOnFace(c) ? current : 0;
  }

  static Bitmap face(Context c, int i) {
    Bitmap frame = Bitmap.createBitmap(396, 396, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(frame);
    int[] a = DotStyle.hero(i);
    Rect bounds = new Rect(a[0], a[1], a[0] + a[2], a[1] + a[3]);
    canvas.drawBitmap(
        DotStyle.bitmap(c, DotStyle.compact(i)),
        null,
        bounds,
        new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
    return frame;
  }

  private ComplicationData make(ComplicationType type, boolean preview) {
    if (type != ComplicationType.PHOTO_IMAGE) return null;
    int i = choice(this, preview);
    Bitmap frame = face(this, i);
    if (i == Portraits.MY && !Portraits.visibleOnFace(this)) frame = face(this, 0);
    PhotoImageComplicationData.Builder data =
        new PhotoImageComplicationData.Builder(
            Icon.createWithBitmap(frame),
            new PlainComplicationText.Builder(getString(R.string.portrait_label)).build());
    if (!preview) {
      Intent intent = new Intent(this, HomeActivity.class);
      data.setTapAction(
          PendingIntent.getActivity(
              this, 4, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
    }
    return data.build();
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
