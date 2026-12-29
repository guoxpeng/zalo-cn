package com.translationandroid.compat;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import com.translationandroid.http.OpenAiCompatibleHttp;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Preview-only bridge for the WeixinFY keyboard panel.
 * S4 improvements:
 * 1. Resolves result/loading views via explicit tag first, then bounded type search, then legacy childAt fallback.
 * 2. Keeps a list of active registrations so coalesced requests notify every eligible subscriber.
 * 3. Existing DONE callback remains solely responsible for copy/commit actions.
 */
public final class LegacyPanelProgress {
  public static final String TAG_RESULT_VIEW = "wxfy_panel_result";
  public static final String TAG_LOADING_VIEW = "wxfy_panel_loading";
  private static final int MAX_SEARCH_DEPTH = 8;
  private static final Handler MAIN = new Handler(Looper.getMainLooper());
  private static final List<Registration> REGISTRATIONS = new CopyOnWriteArrayList<>();

  private static final class Registration {
    final WeakReference<TextView> text;
    final String source;
    final String target;
    final int generation;

    Registration(TextView text, String source, String target, int generation) {
      this.text = new WeakReference<>(text);
      this.source = source;
      this.target = target;
      this.generation = generation;
    }
  }

  private LegacyPanelProgress() {}

  private static Object panelField(String name) throws Exception {
    Field field = Class.forName("com.weixinfy.ui.KeyboardPanel").getDeclaredField(name);
    field.setAccessible(true);
    return field.get(null);
  }

  private static <T extends View> T findByTypeBounded(View root, Class<T> type, int depth) {
    if (root == null || depth > MAX_SEARCH_DEPTH) {
      return null;
    }
    if (type.isInstance(root)) {
      return type.cast(root);
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        T found = findByTypeBounded(group.getChildAt(i), type, depth + 1);
        if (found != null) {
          return found;
        }
      }
    }
    return null;
  }

  private static TextView findResultView(View root) {
    View tagged = root.findViewWithTag(TAG_RESULT_VIEW);
    if (tagged instanceof TextView) {
      return (TextView) tagged;
    }
    ScrollView scroll = findByTypeBounded(root, ScrollView.class, 0);
    if (scroll != null && scroll.getChildCount() > 0 && scroll.getChildAt(0) instanceof TextView) {
      return (TextView) scroll.getChildAt(0);
    }
    try {
      FrameLayout card = (FrameLayout) ((FrameLayout) root).getChildAt(0);
      LinearLayout outer = (LinearLayout) card.getChildAt(0);
      return (TextView) ((ScrollView) outer.getChildAt(3)).getChildAt(0);
    } catch (Throwable ignored) {
      return null;
    }
  }

  private static ProgressBar findLoadingView(View root) {
    View tagged = root.findViewWithTag(TAG_LOADING_VIEW);
    if (tagged instanceof ProgressBar) {
      return (ProgressBar) tagged;
    }
    ProgressBar found = findByTypeBounded(root, ProgressBar.class, 0);
    if (found != null) {
      return found;
    }
    try {
      FrameLayout card = (FrameLayout) ((FrameLayout) root).getChildAt(0);
      LinearLayout outer = (LinearLayout) card.getChildAt(0);
      return (ProgressBar) outer.getChildAt(1);
    } catch (Throwable ignored) {
      return null;
    }
  }

  private static void pruneDead() {
    for (Registration reg : REGISTRATIONS) {
      if (reg.text.get() == null) {
        REGISTRATIONS.remove(reg);
      }
    }
  }

  public static void apply(ViewGroup parent, View root) {
    TextView result = root == null ? null : findResultView(root);
    ProgressBar loading = root == null ? null : findLoadingView(root);
    try {
      Class.forName("com.translationpanel.PanelStyler")
          .getMethod("apply", ViewGroup.class, View.class)
          .invoke(null, parent, root);
    } catch (Throwable ignored) {
    }
    pruneDead();
    if (result == null || loading == null || loading.getVisibility() != View.VISIBLE) {
      return;
    }
    try {
      String source = (String) panelField("sPanelSource");
      String target = (String) panelField("sPanelLang");
      int generation = (Integer) panelField("sPanelGen");
      // Replace older registrations with identical target view to avoid stale updates.
      for (Registration existing : REGISTRATIONS) {
        TextView view = existing.text.get();
        if (view == null || view == result) {
          REGISTRATIONS.remove(existing);
        }
      }
      REGISTRATIONS.add(new Registration(result, source, target, generation));
    } catch (Throwable ignored) {
    }
  }

  public static OpenAiCompatibleHttp.ProgressListener observe(String source, String target) {
    if (source == null || target == null) {
      return null;
    }
    pruneDead();
    boolean anyMatch = false;
    for (Registration reg : REGISTRATIONS) {
      if (source.equals(reg.source) && target.equals(reg.target)) {
        anyMatch = true;
        break;
      }
    }
    if (!anyMatch) {
      return null;
    }
    return partial -> MAIN.post(() -> {
      for (Registration registration : REGISTRATIONS) {
        if (!source.equals(registration.source) || !target.equals(registration.target)) {
          continue;
        }
        TextView view = registration.text.get();
        if (view == null || !view.isShown()) {
          REGISTRATIONS.remove(registration);
          continue;
        }
        try {
          if ((Integer) panelField("sGen") != registration.generation
              || (Integer) panelField("sPanelGen") != registration.generation) {
            REGISTRATIONS.remove(registration);
            continue;
          }
          if (!registration.target.equals(panelField("sPanelLang"))) {
            REGISTRATIONS.remove(registration);
            continue;
          }
          view.setText(partial + " …");
        } catch (Throwable ignored) {
        }
      }
    });
  }
}
