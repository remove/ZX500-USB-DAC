package com.zx.dac;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Window;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.ViewGroup.LayoutParams;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Map;

/* The controller reports live device state. Never infer mode from the last tap. */
public class MainActivity extends Activity {

    static final String SH = "sh /data/local/tmp/usb-dac.sh ";

    final Handler ui = new Handler(Looper.getMainLooper());
    final MainActivity self = this;
    TextView chargeLabel;
    LinearLayout chargeRow;
    boolean chargeSupported;
    private static final int MIN_RETURN = 5, MAX_RETURN = 99;
    private LinearLayout powerRow, batterySetting;
    private Switch batterySwitch;
    private TextView batteryHint, batteryResumeLabel;
    private boolean batteryOnly, canSwitchPower, canEditResume;
    private int batteryResume, batteryLevel;
    int chargeStop, chargeResume;
    ImageButton refreshBtn;
    String mode = "?";
    private boolean volumeSupported;
    LinearLayout volumeRow;
    TextView maxVolLabel;
    int maxVolLimit = 120, maxVol;

    int dp(int v){ return (int)(v * getResources().getDisplayMetrics().density); }

    private static final int MUTED = 0xff595959, TINT = 0xffeeeeee, LINE = 0xffe4e4e4;
    private static final int PANEL = 0xff1e1e1e, PANEL_TEXT = 0xffc8c8c8, PANEL_RULE = 0xff414141;
    private int ink, paper;
    private TextView battery;
    private LinearLayout metrics, settings;
    private boolean compact;
    private final StreamReadings readings = new StreamReadings();
    private final Button[] tabs = new Button[3];
    private final String[] modes = {"DAC","BT","MTP"};
    private final int[] titles = {R.string.btn_dac,R.string.btn_bt,R.string.btn_mtp};
    private final int[] icons = {R.drawable.ic_usb,R.drawable.ic_bluetooth,R.drawable.ic_normal};
    private TextView state, device, codec, sample, bitrate, details, standby;
    private LinearLayout secondSource;
    private boolean multipoint;
    private int statusLabel;
    private Button pairBtn;
    private boolean radio, installed, visible, busy, peerConnected;
    private int generation;
    private volatile Process watcher;

    GradientDrawable rounded(int color, int radius){
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    TextView text(int size, int color, boolean bold){
        TextView t = new TextView(this);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }
    LinearLayout vertical(){
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }
    LinearLayout row(){
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    LinearLayout.LayoutParams flex(){
        return new LinearLayout.LayoutParams(0,LayoutParams.WRAP_CONTENT,1f);
    }
    RippleDrawable surface(int fill, int radius){
        return new RippleDrawable(ColorStateList.valueOf(fill==ink ? 0x44ffffff : 0x20000000),
                rounded(fill,radius), rounded(Color.WHITE,radius));
    }

    Drawable icon(int id, int color){
        Drawable d=getDrawable(id).mutate();
        d.setTint(color);
        return d;
    }

    Button action(int title, boolean primary){
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(title);
        b.setTextSize(15);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextColor(primary ? Color.WHITE : ink);
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setMinHeight(dp(46)); b.setMinimumHeight(dp(46));
        b.setPadding(dp(10),0,dp(10),0);
        b.setStateListAnimator(null);
        b.setBackground(surface(primary ? ink : TINT,12));
        return b;
    }

    Switch toggle(int title){
        Switch s=new Switch(this);
        s.setText(title);
        s.setTextColor(ink);
        s.setTextSize(15);
        s.setMinHeight(dp(48));
        s.setSwitchPadding(dp(8));
        s.setSwitchMinWidth(dp(46));
        s.setSplitTrack(false);
        s.setShowText(false);
        GradientDrawable track=rounded(ink,16);
        track.setSize(dp(46),dp(26));
        s.setTrackDrawable(track);
        s.setTrackTintList(new ColorStateList(new int[][]{
            {android.R.attr.state_checked}, {}
        },new int[]{ink,0xff909090}));
        GradientDrawable knob=rounded(Color.WHITE,12);
        knob.setSize(dp(20),dp(20));
        // A layer inset keeps Switch from subtracting the knob padding
        // from the track bounds on the Walkman's Android 9 framework.
        LayerDrawable thumb=new LayerDrawable(new Drawable[]{knob});
        thumb.setLayerInset(0,dp(3),dp(3),dp(3),dp(3));
        s.setThumbDrawable(thumb);
        s.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        s.setBackground(surface(Color.TRANSPARENT,12));
        return s;
    }

    TextView metric(LinearLayout parent, int title, float weight){
        LinearLayout l = vertical();
        TextView h = text(13,PANEL_TEXT,false);
        h.setText(title);
        l.addView(h);
        TextView v = text(18,Color.WHITE,true);
        v.setText("—"); v.setSingleLine();
        v.setAutoSizeTextTypeUniformWithConfiguration(11,18,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        l.addView(v,new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,dp(29)));
        parent.addView(l,new LinearLayout.LayoutParams(0,LayoutParams.WRAP_CONTENT,weight));
        return v;
    }
    void rule(LinearLayout parent, int color, int top){
        View v = new View(this);
        v.setBackgroundColor(color);
        LinearLayout.LayoutParams params = lp(dp(top));
        params.height = Math.max(1,dp(1));
        parent.addView(v,params);
    }

    ImageView tile(int image){
        ImageView v=new ImageView(this);
        v.setImageDrawable(icon(image,ink));
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setBackground(rounded(TINT,11));
        return v;
    }

    LinearLayout setting(int image, int title, TextView value, View.OnClickListener click){
        LinearLayout item=row();
        item.setMinimumHeight(dp(compact ? 52 : 63));
        item.setBackground(surface(Color.TRANSPARENT,12));
        item.setOnClickListener(click);
        item.setFocusable(true);
        item.addView(tile(image),dp(34),dp(34));
        TextView name=text(15,ink,true);
        name.setText(title);
        name.setPadding(dp(10),0,dp(6),0);
        item.addView(name);
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        value.setCompoundDrawablesWithIntrinsicBounds(null,null,icon(R.drawable.ic_next,MUTED),null);
        value.setCompoundDrawablePadding(dp(2));
        item.addView(value,flex());
        return item;
    }

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        ink=getColor(R.color.ink);
        paper=getColor(R.color.paper);
        compact=getResources().getConfiguration().screenHeightDp < 560;
        int gap=dp(compact ? 9 : 14);
        getWindow().setStatusBarColor(paper);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        LinearLayout root = vertical();
        root.setPadding(dp(16),dp(compact ? 4 : 10),dp(16),gap);
        LinearLayout head = row();
        TextView title = text(25,ink,true);
        title.setText(R.string.app_name);
        head.addView(title,flex());
        battery=text(13,MUTED,true);
        head.addView(battery);
        refreshBtn=new ImageButton(this);
        refreshBtn.setContentDescription(getString(R.string.btn_refresh));
        refreshBtn.setBackground(surface(Color.TRANSPARENT,22));
        refreshBtn.setImageDrawable(icon(R.drawable.ic_refresh,ink));
        refreshBtn.setOnClickListener(v -> refresh());
        head.addView(refreshBtn,dp(44),dp(44));
        root.addView(head);
        LinearLayout bar = row();
        bar.setPadding(dp(4),dp(4),dp(4),dp(4));
        bar.setBackground(rounded(LINE,16));
        for (int i=0;i<3;i++){
            final int target=i;
            Button tab=action(titles[i],false);
            tab.setTextSize(14);
            tab.setPadding(0,dp(compact ? 5 : 8),0,dp(compact ? 5 : 8));
            tab.setCompoundDrawablePadding(dp(3));
            tab.setOnClickListener(v -> select(target,false));
            tabs[i]=tab;
            bar.addView(tab,flex());
        }
        root.addView(bar,lp(gap));
        paintTabs();

        LinearLayout panel=vertical();
        panel.setBackground(rounded(PANEL,18));
        panel.setPadding(dp(16),gap,dp(16),gap);
        LinearLayout source=row();
        device=text(21,Color.WHITE,true);
        device.setSingleLine();
        device.setEllipsize(android.text.TextUtils.TruncateAt.END);
        device.setText("—");
        source.addView(device,flex());
        state=text(13,Color.WHITE,true);
        StateListDrawable badge=new StateListDrawable();
        badge.addState(new int[]{android.R.attr.state_activated},rounded(Color.WHITE,14));
        badge.addState(new int[]{},rounded(PANEL_RULE,14));
        state.setBackground(badge);
        state.setCompoundDrawablePadding(dp(6));
        state.setPadding(dp(10),dp(4),dp(10),dp(4));
        setStatus(R.string.status_reading);
        source.addView(state);
        panel.addView(source);
        secondSource=row();
        standby=text(16,PANEL_TEXT,true);
        standby.setSingleLine();
        standby.setEllipsize(android.text.TextUtils.TruncateAt.END);
        secondSource.addView(standby,flex());
        TextView connected=text(13,Color.WHITE,true);
        connected.setText(R.string.state_idle);
        connected.setBackground(rounded(PANEL_RULE,14));
        connected.setPadding(dp(10),dp(4),dp(10),dp(4));
        secondSource.addView(connected);
        secondSource.setVisibility(View.GONE);
        panel.addView(secondSource,lp(dp(6)));
        details=text(13,PANEL_TEXT,false);
        LinearLayout info=row();
        info.addView(details,flex());
        pairBtn=action(R.string.btn_pair,false);
        pairBtn.setTextSize(13);
        pairBtn.setMinHeight(dp(36));
        pairBtn.setMinimumHeight(dp(36));
        pairBtn.setVisibility(View.GONE);
        pairBtn.setOnClickListener(v -> select(1,true));
        info.addView(pairBtn);
        panel.addView(info,lp(dp(4)));
        metrics=vertical();
        rule(metrics,PANEL_RULE,compact ? 9 : 14);
        LinearLayout values=row();
        codec=metric(values,R.string.metric_codec,0.8f);
        sample=metric(values,R.string.metric_rate,1.05f);
        bitrate=metric(values,R.string.metric_bps,1.2f);
        metrics.addView(values,lp(gap));
        panel.addView(metrics);
        root.addView(panel,lp(gap));

        settings=vertical();
        settings.setPadding(dp(14),gap,dp(14),dp(4));
        settings.setBackground(rounded(Color.WHITE,18));
        TextView caption=text(14,MUTED,true);
        caption.setText(R.string.global_settings);
        settings.addView(caption);
        maxVolLabel=text(14,ink,true);
        volumeRow=setting(R.drawable.ic_volume,R.string.section_max_volume,maxVolLabel,v -> editMaxVol());
        settings.addView(volumeRow,lp(0));
        rule(settings,LINE,0);
        chargeLabel=text(14,ink,true);
        chargeRow=setting(R.drawable.ic_protection,R.string.charge_title,chargeLabel,v -> editCharge());
        settings.addView(chargeRow,lp(0));

        powerRow=vertical();
        rule(powerRow,LINE,0);
        LinearLayout power=row();
        batteryResumeLabel=text(14,ink,true);
        batterySetting=setting(R.drawable.ic_battery,R.string.battery_only,batteryResumeLabel,
                v -> editBatteryResume());
        power.addView(batterySetting,flex());
        View divider=new View(this);
        divider.setBackgroundColor(LINE);
        power.addView(divider,Math.max(1,dp(1)),dp(24));
        batterySwitch=toggle(R.string.battery_only);
        batterySwitch.setText("");
        batterySwitch.setContentDescription(getString(R.string.battery_only));
        batterySwitch.setMinHeight(dp(compact ? 52 : 63));
        batterySwitch.setPadding(dp(10),0,dp(3),0);
        batterySwitch.setOnCheckedChangeListener((button, checked) -> {
            if (checked == batteryOnly) return; // Rendering a device snapshot.
            button.setChecked(batteryOnly);
            if (busy || !canSwitchPower) return;
            beginAction();
            bg(() -> {
                SuResult result=runSu(SH+"battery "+(checked ? "on" : "off"));
                if (!result.ok) toast(getString(R.string.battery_failed));
                ui.post(this::refresh);
            });
        });
        power.addView(batterySwitch);
        powerRow.addView(power,lp(0));
        batteryHint=text(12,MUTED,false);
        batteryHint.setPadding(0,0,0,dp(8));
        powerRow.addView(batteryHint);
        settings.addView(powerRow);
        root.addView(settings,lp(gap));
        // Large fonts and unusually short windows can still reach every control.
        ScrollView scroll=new ScrollView(this);
        scroll.setBackgroundColor(paper);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.addView(root);
        setContentView(scroll);
        setControlsEnabled(false);
    }

    void paintTabs(){
        for(int i=0;i<3;i++){
            boolean selected=modes[i].equals(mode);
            Button tab=tabs[i];
            int color=selected ? Color.WHITE : MUTED;
            tab.setSelected(selected);
            tab.setTextColor(color);
            tab.setBackground(surface(selected ? ink : Color.TRANSPARENT,12));
            android.graphics.drawable.Drawable icon=getDrawable(icons[i]).mutate();
            icon.setTint(color);
            tab.setCompoundDrawablesWithIntrinsicBounds(null,icon,null,null);
        }
    }

    LinearLayout.LayoutParams lp(int topMargin){
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        p.topMargin = topMargin; return p;
    }
    /** Shared layout for settings, mode confirmations and controller errors. */
    private final class Popup {
        final Dialog dialog=new Dialog(MainActivity.this);
        final LinearLayout body=vertical();
        final Button ok=action(android.R.string.ok,true);

        Popup(int title, boolean cancel){
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setDimAmount(0.40f);
            LinearLayout card=vertical();
            card.setPadding(dp(20),dp(20),dp(20),dp(18));
            card.setBackground(rounded(Color.WHITE,22));
            TextView heading=text(21,ink,true);
            heading.setText(title);
            card.addView(heading);
            ScrollView scroll=new ScrollView(MainActivity.this);
            scroll.addView(body);
            LinearLayout.LayoutParams content=lp(dp(16));
            content.weight=1;
            card.addView(scroll,content);
            LinearLayout buttons=row();
            if(cancel){
                Button back=action(android.R.string.cancel,false);
                back.setOnClickListener(v -> dialog.dismiss());
                buttons.addView(back,flex());
                buttons.addView(new View(MainActivity.this),dp(12),1);
            }
            buttons.addView(ok,flex());
            card.addView(buttons,lp(dp(18)));
            dialog.setContentView(card);
        }

        void show(Runnable save){
            ok.setOnClickListener(v -> {
                dialog.dismiss();
                if(save!=null) save.run();
            });
            dialog.show();
            int width=Math.min(dp(400),getWindow().getDecorView().getWidth()-dp(32));
            dialog.getWindow().setLayout(width,LayoutParams.WRAP_CONTENT);
        }
    }

    void message(int title, String message, Runnable confirm){
        Popup popup=new Popup(title,confirm!=null);
        TextView copy=text(15,MUTED,false);
        copy.setText(message);
        copy.setLineSpacing(dp(3),1f);
        popup.body.addView(copy);
        popup.show(confirm);
    }

    /* Result of a `su -c` invocation. Success is decided by the EXIT CODE alone. */
    static class SuResult {
        final boolean ok; final String out; final String err;
        SuResult(boolean ok, String out, String err){ this.ok=ok; this.out=out; this.err=err; }
        String problem(){ String e = err.trim(); return e.isEmpty() ? out.trim() : e; }
    }

    SuResult runSu(String cmd){
        StringBuilder out = new StringBuilder(), err = new StringBuilder();
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su","-c",cmd});
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line; while((line=r.readLine())!=null) out.append(line).append('\n');
            BufferedReader e = new BufferedReader(new InputStreamReader(p.getErrorStream()));
            while((line=e.readLine())!=null) err.append(line).append('\n');
            int rc = p.waitFor();
            return new SuResult(rc == 0, out.toString(), err.toString());
        } catch (Exception ex){
            return new SuResult(false, "", "su failed: " + ex.getMessage());
        }
    }
    void bg(Runnable task){ new Thread(task).start(); }
    void toast(final String s){ ui.post(new Runnable(){ public void run(){ Toast.makeText(self, s, Toast.LENGTH_LONG).show(); }}); }

    void setControlsEnabled(boolean on){
        for(int i=0;i<tabs.length;i++) tabs[i].setEnabled(on && !modes[i].equals(mode));
        pairBtn.setEnabled(on);
        refreshBtn.setEnabled(on);
        volumeRow.setEnabled(on && volumeSupported);
        volumeRow.setAlpha(volumeSupported ? 1f : 0.6f);
        chargeRow.setEnabled(on && chargeSupported);
        batterySetting.setEnabled(on && canEditResume);
        batterySwitch.setEnabled(on && canSwitchPower);
        batterySwitch.setAlpha(canSwitchPower ? 1f : 0.5f);
        chargeRow.setAlpha(chargeSupported ? 1f : 0.6f);
    }

    String volumeCeiling(int index){
        return getString(R.string.maxvol_label, index, maxVolLimit, (index - 120) / 2.0);
    }

    int volumeInput(EditText field){
        String text = field.getText().toString().trim();
        if (!text.matches("[0-9]{1,3}")) return 0;
        int value = Integer.parseInt(text);
        return value >= 1 && value <= maxVolLimit ? value : 0;
    }

    void editMaxVol(){
        Popup popup=new Popup(R.string.section_max_volume,true);
        EditText input = new EditText(this);
        input.setSingleLine(true);
        // Request a number pad without silently stripping a pasted minus or decimal point.
        input.setRawInputType(InputType.TYPE_CLASS_NUMBER);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setContentDescription(getString(R.string.maxvol_range,maxVolLimit));
        input.setText(Integer.toString(maxVol));
        input.setSelectAllOnFocus(true);
        input.setTextSize(30);
        input.setTextColor(ink);
        input.setGravity(Gravity.CENTER);
        GradientDrawable field=rounded(paper,14);
        input.setBackground(field);
        input.setPadding(0,dp(8),0,dp(8));
        popup.body.addView(input,lp(0));
        TextView preview=text(15,ink,true);
        preview.setGravity(Gravity.CENTER);
        popup.body.addView(preview,lp(dp(12)));
        TextView note=text(13,MUTED,false);
        note.setGravity(Gravity.CENTER);
        note.setText(R.string.maxvol_hint);
        popup.body.addView(note,lp(dp(5)));
        Runnable validate = () -> {
            int value = volumeInput(input);
            preview.setText(value > 0 ? volumeCeiling(value) : getString(R.string.maxvol_range, maxVolLimit));
            field.setStroke(value > 0 ? 0 : dp(2), ink);
            popup.ok.setEnabled(value > 0);
            popup.ok.setAlpha(value > 0 ? 1f : 0.4f);
        };
        input.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s, int start, int count, int after){}
            public void onTextChanged(CharSequence s, int start, int before, int count){}
            public void afterTextChanged(Editable s){ validate.run(); }
        });
        input.setOnEditorActionListener((v,id,event) -> {
            if(id!=EditorInfo.IME_ACTION_DONE) return false;
            if(popup.ok.isEnabled()) popup.ok.performClick();
            return true;
        });
        popup.dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        validate.run();
        popup.show(() -> {
            int value=volumeInput(input);
            if(value>0 && value!=maxVol) applyMaxVol(value);
        });
        input.requestFocus();
        input.selectAll();
    }

    void applyMaxVol(int idx){
        beginAction();
        bg(() -> {
            SuResult result = runSu(SH + "maxvol " + idx);
            toast(result.ok ? getString(R.string.maxvol_applied, idx)
                            : getString(R.string.maxvol_failed, result.problem()));
            ui.post(this::refresh);
        });
    }

    void showCharge(Map<String,String> m){
        String active = get(m,"CHARGEACTIVE","");
        String saved = get(m,"CHARGE","0:0");
        chargeSupported = "3".equals(m.get("CONTROL")) && !active.isEmpty();
        String[] limits = saved.split(":");
        chargeStop = limits.length == 2 ? pInt(limits[0]) : 0;
        chargeResume = limits.length == 2 ? pInt(limits[1]) : 0;

        String level = get(m, "BATTERY", "");
        String power = get(m, "BATTERYONLY", "");
        batteryOnly = "1".equals(power);
        boolean available = batteryOnly || "0".equals(power);
        boolean connected = "1".equals(m.get("USBPOWER"));
        batteryLevel = pInt(level);
        int threshold = pInt(get(m,"BATTERYRESUME",""));
        canEditResume = available && threshold >= MIN_RETURN && threshold <= MAX_RETURN;
        // Older controllers only support the original fixed 5% cutoff.
        batteryResume = canEditResume ? threshold : MIN_RETURN;
        batteryResumeLabel.setText(canEditResume ? batteryResume + "%" : "—");
        batterySetting.setContentDescription(getString(R.string.battery_resume_value,batteryResume));
        boolean low = !level.isEmpty() && batteryLevel <= batteryResume;
        canSwitchPower = batteryOnly || (available && connected && !low);
        batterySwitch.setChecked(batteryOnly);
        batteryHint.setVisibility(!canSwitchPower || !canEditResume ? View.VISIBLE : View.GONE);
        batteryHint.setText(!canEditResume ? R.string.battery_missing :
                !connected ? R.string.battery_connect : R.string.battery_low);
        String state = get(m, "BATTERYSTATUS", "");
        int stateLabel = R.string.value_none;
        if ("Charging".equals(state)) stateLabel = R.string.charging;
        if ("Discharging".equals(state)) stateLabel = R.string.discharging;
        if ("Full".equals(state)) stateLabel = R.string.full;
        if ("Not charging".equals(state)) stateLabel = R.string.not_charging;
        if (connected && chargeSupported && !"0:0".equals(active) && "0".equals(m.get("ICHG")))
            stateLabel = R.string.charge_paused;
        if (batteryOnly) stateLabel = R.string.discharging;
        String summary;
        if (!chargeSupported) summary = getString(R.string.charge_unsupported);
        else if (!active.equals(saved))
            summary = getString(R.string.charge_mismatch);
        else summary = (chargeStop == 0 ? ChargeSteps.percent(ChargeSteps.LAST) : chargeStop) + "%";
        battery.setText(level.isEmpty() ? "" : level + "% · " + getString(stateLabel));
        chargeLabel.setText(summary);
    }

    SeekBar slider(boolean stepped){
        SeekBar bar=new SeekBar(this){
            @Override protected void onSizeChanged(int w, int h, int oldw, int oldh){
                // Centre the track endpoints above the first and last percentages.
                int inset=stepped ? w/(2*(ChargeSteps.LAST+1)) : dp(14);
                setPadding(inset,0,inset,0);
                super.onSizeChanged(w,h,oldw,oldh);
            }
        };
        bar.setMinimumHeight(dp(44));
        bar.setProgressTintList(ColorStateList.valueOf(ink));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(0xffababab));
        bar.setThumbTintList(null);
        GradientDrawable thumb=rounded(ink,12);
        thumb.setSize(dp(22),dp(22));
        thumb.setStroke(dp(3),Color.WHITE);
        bar.setThumb(thumb);
        bar.setThumbOffset(dp(11));
        bar.setSplitTrack(false);
        if(stepped){
            GradientDrawable tick=rounded(ink,4);
            tick.setSize(dp(6),dp(6));
            bar.setTickMark(tick);
        }
        return bar;
    }

    void editBatteryResume(){
        if(busy || !canEditResume) return;
        Popup popup=new Popup(R.string.battery_resume_title,true);
        LinearLayout panel=vertical();
        panel.setBackground(rounded(paper,16));
        panel.setPadding(dp(12),dp(12),dp(12),dp(6));
        popup.body.addView(panel,lp(0));
        LinearLayout controls=row();
        Button less=action(R.string.battery_less,false);
        Button more=action(R.string.battery_more,false);
        TextView value=text(28,ink,true);
        value.setGravity(Gravity.CENTER);
        controls.addView(less,dp(46),dp(46));
        controls.addView(value,flex());
        controls.addView(more,dp(46),dp(46));
        panel.addView(controls,lp(0));
        SeekBar level=slider(false);
        level.setMin(MIN_RETURN);
        level.setMax(MAX_RETURN);
        level.setKeyProgressIncrement(1);
        level.setProgress(batteryResume);
        panel.addView(level,LayoutParams.MATCH_PARENT,dp(44));
        TextView note=text(14,MUTED,false);
        note.setGravity(Gravity.CENTER);
        popup.body.addView(note,lp(dp(14)));
        Runnable update=() -> {
            int n=level.getProgress();
            value.setText(n+"%");
            level.setContentDescription(getString(R.string.battery_resume_value,n));
            less.setEnabled(n>MIN_RETURN);
            more.setEnabled(n<MAX_RETURN);
            less.setAlpha(less.isEnabled() ? 1f : 0.35f);
            more.setAlpha(more.isEnabled() ? 1f : 0.35f);
            note.setText(batteryOnly && batteryLevel>0 && n>=batteryLevel
                    ? R.string.battery_return_now : R.string.battery_hint);
        };
        less.setOnClickListener(v -> level.incrementProgressBy(-1));
        more.setOnClickListener(v -> level.incrementProgressBy(1));
        level.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int progress,boolean fromUser){ update.run(); }
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        });
        update.run();
        popup.show(() -> {
            int n=level.getProgress();
            if(n==batteryResume || !canEditResume || busy) return;
            beginAction();
            bg(() -> {
                SuResult result=runSu(SH+"battery resume "+n);
                if(!result.ok) toast(getString(R.string.battery_resume_failed));
                ui.post(this::refresh);
            });
        });
    }

    void editCharge(){
        Popup popup=new Popup(R.string.charge_title,true);
        LinearLayout panel=vertical();
        panel.setBackground(rounded(paper,16));
        panel.setPadding(dp(5),dp(14),dp(5),dp(10));
        popup.body.addView(panel,lp(0));
        TextView limit=text(23,ink,true);
        limit.setGravity(Gravity.CENTER);
        panel.addView(limit);

        SeekBar stop=slider(true);
        stop.setMax(ChargeSteps.LAST);
        stop.setKeyProgressIncrement(1);
        stop.setProgress(ChargeSteps.index(chargeStop));
        panel.addView(stop,LayoutParams.MATCH_PARENT,dp(44));
        LinearLayout scale=row();
        TextView[] marks = new TextView[ChargeSteps.LAST + 1];
        for (int i = 0; i < marks.length; i++){
            TextView mark=text(13,MUTED,true);
            mark.setText(ChargeSteps.percent(i)+"%");
            mark.setSingleLine();
            mark.setAutoSizeTextTypeUniformWithConfiguration(10,13,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            mark.setGravity(Gravity.CENTER);
            StateListDrawable fill=new StateListDrawable();
            fill.addState(new int[]{android.R.attr.state_selected},surface(ink,10));
            fill.addState(new int[]{},surface(Color.TRANSPARENT,10));
            mark.setBackground(fill);
            final int index=i;
            mark.setOnClickListener(v -> stop.setProgress(index));
            marks[i]=mark;
            scale.addView(mark,new LinearLayout.LayoutParams(0,dp(33),1));
        }
        panel.addView(scale);

        TextView detail=text(15,ink,true);
        detail.setGravity(Gravity.CENTER);
        popup.body.addView(detail,lp(dp(14)));
        Switch custom=toggle(R.string.charge_custom);
        custom.setChecked(chargeStop>0 && chargeResume!=chargeStop-ChargeSteps.DEFAULT_GAP);
        popup.body.addView(custom,lp(dp(4)));
        SeekBar resume=slider(false);
        resume.setMin(ChargeSteps.MIN_RESUME);
        resume.setMax(ChargeSteps.maxResume(stop.getProgress()));
        resume.setProgress(ChargeSteps.resume(stop.getProgress(),chargeResume));
        resume.setKeyProgressIncrement(1);
        popup.body.addView(resume,LayoutParams.MATCH_PARENT,dp(44));

        Runnable update=() -> {
            int index=stop.getProgress();
            int upper=ChargeSteps.percent(index);
            boolean limited=index!=ChargeSteps.LAST;
            resume.setMax(ChargeSteps.maxResume(index));
            if(!custom.isChecked()) resume.setProgress(ChargeSteps.resume(index,0));
            int lower=resume.getProgress();
            limit.setText(getString(R.string.charge_stop,upper));
            stop.setContentDescription(limit.getText());
            for(int i=0;i<marks.length;i++){
                marks[i].setTextColor(i==index ? Color.WHITE : MUTED);
                marks[i].setSelected(i==index);
            }
            detail.setText(limited ? getString(R.string.charge_resume,lower) : getString(R.string.charge_unlimited));
            resume.setContentDescription(detail.getText());
            custom.setEnabled(limited);
            custom.setAlpha(limited ? 1f : 0.4f);
            resume.setVisibility(custom.isChecked() ? View.VISIBLE : View.GONE);
            resume.setEnabled(limited);
            resume.setAlpha(limited ? 1f : 0.4f);
        };
        SeekBar.OnSeekBarChangeListener change=new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser){ update.run(); }
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        };
        stop.setOnSeekBarChangeListener(change);
        resume.setOnSeekBarChangeListener(change);
        custom.setOnCheckedChangeListener((button,checked) -> update.run());
        update.run();
        popup.show(() -> {
            int lower=custom.isChecked() ? resume.getProgress() : 0;
            String args=ChargeSteps.arguments(stop.getProgress(),lower);
            beginAction();
            bg(() -> {
                SuResult result=runSu(SH+"chargelimit "+args);
                if(!result.ok) toast(getString(R.string.charge_failed,result.problem()));
                ui.post(this::refresh);
            });
        });
    }

    @Override protected void onResume(){
        super.onResume();
        visible=true;
        if(!busy) refresh();
    }
    @Override protected void onPause(){
        visible=false;
        stopWatch();
        super.onPause();
    }
    void stopWatch(){
        generation++;
        Process p=watcher;
        watcher=null;
        if(p!=null) p.destroy();
        readings.reset();
    }
    void beginAction(){
        busy=true;
        stopWatch();
        setControlsEnabled(false);
    }
    void refresh(){
        busy=false;
        stopWatch();
        if(!visible) return;
        final int token=generation;
        setControlsEnabled(false);
        setStatus(R.string.status_reading);
        bg(() -> {
            StringBuilder response=new StringBuilder();
            Process proc=null;
            try {
                proc=new ProcessBuilder("su","-c",SH+"watch").redirectErrorStream(true).start();
                final Process started=proc;
                ui.post(() -> {
                    if(token!=generation) started.destroy();
                    else watcher=started;
                });
                try(BufferedReader reader=new BufferedReader(new InputStreamReader(proc.getInputStream()))){
                    String line;
                    while((line=reader.readLine())!=null){
                        if("END_STATUS".equals(line)){
                            Map<String,String> fields=parse(response.toString());
                            response.setLength(0);
                            ui.post(() -> {if(token==generation) render(fields);});
                        } else if(response.length()<4096) response.append(line).append('\n');
                    }
                }
            } catch(Exception ex){ response.append(ex.getMessage()); }
            finally { if(proc!=null) proc.destroy(); }
            final String message=response.toString().trim();
            ui.post(() -> {
                if(token!=generation) return;
                mode="?"; paintTabs();
                setControlsEnabled(false);
                metrics.setVisibility(View.GONE);
                refreshBtn.setEnabled(true);
                setStatus(R.string.state_error);
                clearMetrics();
                device.setText("—");
                pairBtn.setVisibility(View.GONE);
                settings.setVisibility(View.GONE);
                details.setText(message.contains("usage:") ? getString(R.string.update_script)
                        : getString(R.string.status_no_root,message));
            });
        });
    }
    void setStatus(int label){
        // The source can start or pause without changing its connection.
        if(statusLabel==label) return;
        statusLabel=label;
        boolean streaming=label==R.string.state_receive || label==R.string.state_play;
        boolean connected=streaming || label==R.string.state_idle || label==R.string.state_paused;
        state.setActivated(connected);
        state.setTextColor(connected ? ink : Color.WHITE);
        int color=Color.TRANSPARENT;
        if(streaming) color=getColor(R.color.status_streaming);
        else if(label==R.string.state_idle) color=getColor(R.color.status_connected);
        else if(label==R.string.state_paused) color=getColor(R.color.status_paused);
        else if(label==R.string.state_wait) color=getColor(R.color.status_waiting);
        else if(label==R.string.state_error) color=getColor(R.color.status_error);
        GradientDrawable dot=rounded(color,4);
        dot.setSize(dp(8),dp(8));
        if(color==Color.TRANSPARENT){
            dot.setStroke(Math.max(1,dp(1)),PANEL_TEXT);
        }
        state.setCompoundDrawablesWithIntrinsicBounds(dot,null,null,null);
        state.setText(label);
    }

    void clearMetrics(){
        secondSource.setVisibility(View.GONE);
        pairBtn.setVisibility(View.GONE);
        codec.setText("—"); sample.setText("—"); bitrate.setText("—");
        details.setText(""); battery.setText("");
    }

    void render(Map<String,String> m){
        String current=get(m,"MODE","?");
        if(!current.equals(mode)){
            mode=current;
            paintTabs();
            readings.reset();
        }
        installed="1".equals(m.get("BTREADY"));
        radio="1".equals(m.get("RADIO"));
        boolean dac="DAC".equals(mode), bt="BT".equals(mode);
        peerConnected=false;
        multipoint=bt && "1".equals(m.get("BTMULTI"));
        String other=multipoint ? get(m,"BTOTHER","") : "";
        boolean dual=!other.isEmpty();
        secondSource.setVisibility(dual ? View.VISIBLE : View.GONE);
        standby.setText(other);
        boolean connected=false, playing=false;
        int hz=0, bps=0;
        String format="—";
        if(dac){
            connected="configured".equals(m.get("USBSTATE"));
            device.setText(connected ? R.string.usb_host : R.string.usb_empty);
            if(connected){
                format="PCM";
                hz=pInt(get(m,"HOSTRATE","0"));
                bps=readings.usb(hz,get(m,"USBFRAMES",""),get(m,"USBTIME",""));
                playing=bps>0;
            }else readings.reset();
            details.setText(getString(R.string.usb_details,fmtVolume(get(m,"VOLUME",""),get(m,"MUTE",""))));
        }else if(bt){
            String name=get(m,"BTNAME","");
            format=get(m,"BTCODEC","—");
            hz=pInt(get(m,"BTRATE","0"));
            peerConnected=connected=!name.isEmpty() || hz>0;
            device.setText(!name.isEmpty() ? name : getString(connected ? R.string.bt_peer : R.string.bt_empty));
            long last=0;
            try {last=Long.parseLong(get(m,"BTLAST","0"));} catch(NumberFormatException ignored){}
            playing=StreamReadings.fresh(last,android.os.SystemClock.elapsedRealtime());
            bps=playing ? pInt(get(m,"BTBPS","0")) : 0;
            if(dual){
                if(name.equals(other)){
                    boolean first="1".equals(m.get("BTSLOT"));
                    device.setText(name+" · "+(first ? 1 : 2));
                    standby.setText(name+" · "+(first ? 2 : 1));
                }
                details.setText(R.string.bt_dual);
            }else details.setText("1".equals(m.get("BTPAIR")) ? R.string.pair_open : R.string.pair_closed);
        }else{
            device.setText(R.string.normal_device);
            details.setText(R.string.normal_hint);
        }
        setStatus(!dac && !bt ? R.string.state_normal :
                playing ? (dac ? R.string.state_receive : R.string.state_play) : !connected ? R.string.state_wait :
                bt && hz>0 ? R.string.state_paused : R.string.state_idle);
        codec.setText(format);
        sample.setText(hz>0 ? fmtRate(hz) : "—");
        bitrate.setText(StreamReadings.bitrate(bps));
        pairBtn.setVisibility(bt && !dual && !"1".equals(m.get("BTPAIR")) ? View.VISIBLE : View.GONE);
        metrics.setVisibility(dac || bt ? View.VISIBLE : View.GONE);
        settings.setVisibility(View.VISIBLE);
        int lim=pInt(get(m,"MAXVOLLIMIT","120"));
        if(lim>=1 && lim<=120) maxVolLimit=lim;
        maxVol=Math.max(1,Math.min(maxVolLimit,pInt(get(m,"MAXVOL","100"))));
        int active=pInt(get(m,"MAXVOLACTIVE","0"));
        String ceiling=maxVol+" / "+maxVolLimit;
        volumeSupported="3".equals(m.get("CONTROL")) && active>0 && active<=maxVolLimit;
        if(!volumeSupported) ceiling=getString(R.string.charge_unsupported);
        else if(active!=maxVol) ceiling+="\n"+getString(R.string.maxvol_active,active);
        maxVolLabel.setText(ceiling);
        showCharge(m);
        setControlsEnabled(true);
    }

    void select(int target, boolean pair){
        if(busy) return;
        if(target==1 && !installed){
            toast(getString(R.string.bt_missing));
            return;
        }
        Runnable apply=() -> {
            beginAction();
            setStatus(R.string.switching);
            clearMetrics();
            String arg=pair ? "pair" : new String[]{"usb","bt","normal"}[target];
            bg(() -> {
                SuResult result=runSu(SH+"select "+arg);
                ui.post(() -> {
                    refresh();
                    if(!result.ok && visible && !isFinishing())
                        message(R.string.switch_error,result.problem(),null);
                });
            });
        };
        if(target==1 && (radio || pair && peerConnected && !multipoint)){
            message(titles[target],getString(pair ? R.string.pair_prompt : R.string.radio_prompt),apply);
        }else apply.run();
    }

    /* Show the host rate as kHz (e.g. 44100 -> "44.1 kHz", 384000 -> "384 kHz"). */
    String fmtRate(int hz){
        if (hz % 1000 == 0) return (hz/1000) + " kHz";
        return String.format("%.1f kHz", hz/1000.0);
    }

    /* VOLUME is signed Q8.8 dB; MUTE is 0/1. Show e.g. "-27.5 dB" or "静音 (-27.5 dB)". */
    String fmtVolume(String volQ8, String mute){
        if (volQ8 == null || volQ8.isEmpty()) return getString(R.string.value_none);
        double db;
        try { db = Integer.parseInt(volQ8.trim()) / 256.0; } catch (Exception e){ return getString(R.string.value_none); }
        String s = String.format("%.1f dB", db);
        return "1".equals(mute.trim()) ? getString(R.string.volume_muted, s) : s;
    }

    Map<String,String> parse(String s){
        Map<String,String> m = new HashMap<String,String>();
        for(String line : s.split("\n")){ int i=line.indexOf('='); if(i>0) m.put(line.substring(0,i).trim(), line.substring(i+1).trim()); }
        return m;
    }
    String get(Map<String,String> m,String k,String d){ String v=m.get(k); return v==null||v.isEmpty()?d:v; }
    int pInt(String s){ try{ return Integer.parseInt(s.trim()); }catch(Exception e){ return 0; } }
}
