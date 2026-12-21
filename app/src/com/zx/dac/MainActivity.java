package com.zx.dac;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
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
import android.widget.CheckBox;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Map;

/* The gadget is output-only with native eight-rate switching. The host selects
 * sample rate, volume and mute; the app brings the DAC up and reports its state. */
public class MainActivity extends Activity {

    static final String SH = "sh /data/local/tmp/usb-dac.sh ";

    final Handler ui = new Handler(Looper.getMainLooper());
    final MainActivity self = this;
    TextView status, chargeLabel;
    Button chargeBtn;
    boolean chargeSupported;
    int chargeStop, chargeResume;
    Button dacBtn, mtpBtn, refreshBtn;
    String mode = "?";
    /* Highest Sony hardware index the host slider may reach. Applied by
     * usb-dac.sh the next time DAC mode starts, not to the running stream. */
    Button maxVolBtn;
    TextView maxVolLabel;
    int maxVolLimit = 120, maxVol;

    int dp(int v){ return (int)(v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(24));
        root.setBackgroundColor(Color.WHITE);

        TextView title = new TextView(this);
        title.setText("ZX500 USB-DAC");
        title.setTextSize(24); title.setTextColor(Color.parseColor("#111111"));
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText(R.string.subtitle);
        sub.setTextSize(13); sub.setTextColor(Color.parseColor("#888888"));
        sub.setPadding(0,0,0,dp(16));
        root.addView(sub);

        status = new TextView(this);
        status.setTextSize(15); status.setTextColor(Color.parseColor("#222222"));
        status.setPadding(dp(16),dp(16),dp(16),dp(16));
        status.setBackgroundColor(Color.parseColor("#F2F3F5"));
        status.setText(R.string.status_reading);
        root.addView(status, lp(dp(12)));

        root.addView(label(getString(R.string.section_usb_mode)));
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        dacBtn = new Button(this); dacBtn.setText(R.string.btn_dac);
        mtpBtn = new Button(this); mtpBtn.setText(R.string.btn_mtp);
        modeRow.addView(dacBtn, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        modeRow.addView(mtpBtn, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        root.addView(modeRow, lp(dp(8)));

        LinearLayout volumeRow = new LinearLayout(this);
        volumeRow.setGravity(Gravity.CENTER_VERTICAL);
        maxVolLabel = new TextView(this);
        maxVolLabel.setTextSize(14);
        maxVolLabel.setTextColor(Color.parseColor("#222222"));
        volumeRow.addView(maxVolLabel, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        maxVolBtn = new Button(this);
        maxVolBtn.setText(R.string.maxvol_edit);
        maxVolBtn.setOnClickListener(v -> editMaxVol());
        volumeRow.addView(maxVolBtn);
        root.addView(volumeRow, lp(dp(14)));

        chargeLabel = label("");
        root.addView(chargeLabel);
        chargeBtn = new Button(this);
        chargeBtn.setText(R.string.charge_title);
        chargeBtn.setOnClickListener(v -> editCharge());
        root.addView(chargeBtn, lp(dp(4)));

        refreshBtn = new Button(this); refreshBtn.setText(R.string.btn_refresh);
        root.addView(refreshBtn, lp(dp(16)));

        TextView note = new TextView(this);
        note.setText(R.string.note);
        note.setTextSize(12); note.setTextColor(Color.parseColor("#999999"));
        note.setPadding(0,dp(20),0,0);
        root.addView(note);

        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(Color.WHITE); sv.addView(root);
        setContentView(sv);

        dacBtn.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){ switchToDac(); }});
        mtpBtn.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){ switchToMtp(); }});
        refreshBtn.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){ refresh(); }});

        refresh();
    }

    LinearLayout.LayoutParams lp(int topMargin){
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        p.topMargin = topMargin; return p;
    }
    TextView label(String s){
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(13); t.setTextColor(Color.parseColor("#555555"));
        t.setPadding(0,dp(16),0,dp(4)); return t;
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
        boolean dac = "DAC".equals(mode);
        dacBtn.setEnabled(on && !dac);
        mtpBtn.setEnabled(on && dac);
        refreshBtn.setEnabled(on);
        maxVolBtn.setEnabled(on);
        chargeBtn.setEnabled(on && chargeSupported);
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
        AlertDialog.Builder builder = new AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert);
        Context context = builder.getContext();
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(24), dp(8), dp(24), dp(8));
        EditText input = new EditText(context);
        input.setSingleLine(true);
        // Request a number pad without silently stripping a pasted minus or decimal point.
        input.setRawInputType(InputType.TYPE_CLASS_NUMBER);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setHint(getString(R.string.maxvol_range, maxVolLimit));
        input.setText(Integer.toString(maxVol));
        input.setSelectAllOnFocus(true);
        input.setTextSize(24);
        panel.addView(input);
        TextView preview = new TextView(context);
        panel.addView(preview);
        panel.addView(label(getString(R.string.maxvol_hint)));

        AlertDialog dialog = builder.setTitle(R.string.section_max_volume).setView(panel)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, (d, which) -> {
                int value = volumeInput(input);
                if (value > 0 && value != maxVol) applyMaxVol(value);
            }).create();
        Runnable validate = () -> {
            int value = volumeInput(input);
            preview.setText(value > 0 ? volumeCeiling(value) : getString(R.string.maxvol_range, maxVolLimit));
            preview.setTextColor(value > 0 ? 0xff00695c : 0xffb3261e);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(value > 0);
        };
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
        input.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s, int start, int count, int after){}
            public void onTextChanged(CharSequence s, int start, int before, int count){}
            public void afterTextChanged(Editable s){ validate.run(); }
        });
        validate.run();
        input.requestFocus();
        input.selectAll();
    }

    void applyMaxVol(int idx){
        setControlsEnabled(false);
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
        chargeSupported = !active.isEmpty();
        String[] limits = saved.split(":");
        chargeStop = limits.length == 2 ? pInt(limits[0]) : 0;
        chargeResume = limits.length == 2 ? pInt(limits[1]) : 0;

        String level = get(m, "BATTERY", "");
        String state = get(m, "BATTERYSTATUS", "");
        int stateLabel = R.string.value_none;
        if ("Charging".equals(state)) stateLabel = R.string.charging;
        if ("Discharging".equals(state)) stateLabel = R.string.discharging;
        if ("Full".equals(state)) stateLabel = R.string.full;
        if ("Not charging".equals(state)) stateLabel = R.string.not_charging;
        if (chargeSupported && !"0:0".equals(active) && "0".equals(m.get("ICHG")))
            stateLabel = R.string.charge_paused;
        String summary;
        if (!chargeSupported) summary = getString(R.string.charge_unsupported);
        else if (!active.equals("DAC".equals(mode) ? saved : "0:0"))
            summary = getString(R.string.charge_mismatch);
        else if (chargeStop == 0) summary = getString(R.string.charge_off);
        else summary = getString(R.string.charge_summary, chargeStop, chargeResume);
        chargeLabel.setText((level.isEmpty() ? "" : level + "% · " + getString(stateLabel) + "\n") + summary);
    }

    void editCharge(){
        AlertDialog.Builder dialog = new AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert);
        Context context = dialog.getContext();
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16), dp(8), dp(16), dp(12));

        TextView limit = new TextView(context);
        limit.setGravity(Gravity.CENTER);
        limit.setTextSize(25);
        limit.setTextColor(Color.parseColor("#00695C"));
        panel.addView(limit);

        SeekBar stop = new SeekBar(context){
            @Override protected void onSizeChanged(int w, int h, int oldw, int oldh){
                // Align both ends of the track with the centres of the outer labels.
                int inset = w / (2 * (ChargeSteps.LAST + 1));
                setPadding(inset, 0, inset, 0);
                super.onSizeChanged(w, h, oldw, oldh);
            }
        };
        stop.setMax(ChargeSteps.LAST);
        stop.setKeyProgressIncrement(1);
        stop.setProgress(ChargeSteps.index(chargeStop));
        stop.setMinimumHeight(dp(44));
        GradientDrawable tick = new GradientDrawable();
        tick.setShape(GradientDrawable.OVAL);
        tick.setSize(dp(5), dp(5));
        tick.setColor(Color.parseColor("#00796B"));
        stop.setTickMark(tick);
        panel.addView(stop);
        LinearLayout scale = new LinearLayout(context);
        TextView[] marks = new TextView[ChargeSteps.LAST + 1];
        for (int i = 0; i < marks.length; i++){
            TextView mark = new TextView(context);
            mark.setText(ChargeSteps.percent(i) + "%");
            mark.setTextSize(12);
            mark.setGravity(Gravity.CENTER);
            mark.setPadding(0, 0, 0, dp(8));
            final int index = i;
            mark.setOnClickListener(v -> stop.setProgress(index));
            marks[i] = mark;
            scale.addView(mark, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        }
        panel.addView(scale);

        TextView detail = label("");
        detail.setGravity(Gravity.CENTER);
        detail.setPadding(0, dp(4), 0, dp(6));
        panel.addView(detail);
        CheckBox custom = new CheckBox(context);
        custom.setText(R.string.charge_custom);
        custom.setChecked(chargeStop > 0 && chargeResume != chargeStop - ChargeSteps.GAP);
        panel.addView(custom);
        SeekBar resume = new SeekBar(context);
        resume.setMax(ChargeSteps.percent(stop.getProgress()) - ChargeSteps.GAP - ChargeSteps.MIN_RESUME);
        resume.setProgress(ChargeSteps.resume(stop.getProgress(), chargeResume) - ChargeSteps.MIN_RESUME);
        panel.addView(resume);

        Runnable update = () -> {
            int index = stop.getProgress();
            int upper = ChargeSteps.percent(index);
            boolean limited = index != ChargeSteps.LAST;
            resume.setMax(upper - ChargeSteps.GAP - ChargeSteps.MIN_RESUME);
            if (!custom.isChecked()) resume.setProgress(resume.getMax());
            int lower = resume.getProgress() + ChargeSteps.MIN_RESUME;
            String title = getString(R.string.charge_stop, upper);
            limit.setText(title);
            stop.setContentDescription(title);
            for (int i = 0; i < marks.length; i++){
                marks[i].setTextColor(i == index ? 0xff00695c : 0xff555555);
                marks[i].setTypeface(null, i == index ? Typeface.BOLD : Typeface.NORMAL);
            }
            detail.setText(limited ? getString(R.string.charge_resume, lower) : getString(R.string.charge_unlimited));
            resume.setContentDescription(detail.getText());
            custom.setVisibility(limited ? View.VISIBLE : View.GONE);
            resume.setVisibility(limited && custom.isChecked() ? View.VISIBLE : View.GONE);
        };
        SeekBar.OnSeekBarChangeListener change = new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser){ update.run(); }
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        };
        stop.setOnSeekBarChangeListener(change);
        resume.setOnSeekBarChangeListener(change);
        custom.setOnCheckedChangeListener((button, checked) -> update.run());
        update.run();
        ScrollView scroll = new ScrollView(context);
        scroll.addView(panel);
        dialog.setTitle(R.string.charge_title).setView(scroll)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, (d, which) -> {
                int lower = custom.isChecked() ? resume.getProgress() + ChargeSteps.MIN_RESUME : 0;
                String args = ChargeSteps.arguments(stop.getProgress(), lower);
                setControlsEnabled(false);
                bg(() -> {
                    SuResult result = runSu(SH + "chargelimit " + args);
                    if (!result.ok) toast(getString(R.string.charge_failed, result.problem()));
                    ui.post(this::refresh);
                });
            }).show();
    }

    void refresh(){
        setControlsEnabled(false);
        status.setText(R.string.status_reading);
        bg(new Runnable(){ public void run(){
            final SuResult res = runSu(SH + "appstatus");
            final Map<String,String> m = parse(res.out);
            ui.post(new Runnable(){ public void run(){
                if(!res.ok){
                    chargeLabel.setText("");
                    status.setText(getString(R.string.status_no_root, res.problem()));
                    setControlsEnabled(false);
                    refreshBtn.setEnabled(true);
                    return;
                }
                mode = get(m,"MODE","?");
                int bits = pInt(get(m,"BITS","24"));
                int host = pInt(get(m,"HOSTRATE","0"));
                boolean dac = "DAC".equals(mode);
                boolean fine = "fine".equals(get(m,"DRIFT","fine"));

                StringBuilder s = new StringBuilder();
                s.append(getString(R.string.row_mode, getString(dac ? R.string.mode_dac : R.string.mode_mtp)));
                if (dac) {
                    s.append(getString(R.string.row_rate, host > 0
                            ? getString(R.string.rate_from_host, fmtRate(host))
                            : getString(R.string.rate_idle)));
                    s.append(getString(R.string.row_bits, bits));
                    s.append(getString(R.string.row_drift, getString(fine ? R.string.drift_on : R.string.drift_off)));
                    s.append(getString(R.string.row_volume, fmtVolume(get(m,"VOLUME",""), get(m,"MUTE",""))));
                } else {
                    s.append(getString(R.string.hint_not_dac));
                }
                s.append(getString(R.string.row_autostart,
                        getString("1".equals(get(m,"AUTOSTART","0")) ? R.string.yes : R.string.no)));
                status.setText(s.toString());

                int lim = pInt(get(m,"MAXVOLLIMIT","120"));
                if (lim >= 1 && lim <= 120) maxVolLimit = lim;
                maxVol = Math.max(1, Math.min(maxVolLimit, pInt(get(m,"MAXVOL","100"))));
                int active = pInt(get(m,"MAXVOLACTIVE","0"));
                String ceiling = volumeCeiling(maxVol);
                if (dac && active > 0 && active != maxVol)
                    ceiling += "\n" + getString(R.string.maxvol_active, active);
                maxVolLabel.setText(ceiling);
                showCharge(m);

                setControlsEnabled(true);
            }});
        }});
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

    void switchToDac(){
        setControlsEnabled(false);
        bg(new Runnable(){ public void run(){
            SuResult r = runSu(SH + "dac");   // no args: brings the gadget up once, macOS drives rate/volume
            if(r.ok) toast(getString(R.string.dac_entered));
            else     toast(getString(R.string.dac_failed, r.problem()));
            ui.post(new Runnable(){ public void run(){ refresh(); }});
        }});
    }

    void switchToMtp(){
        new AlertDialog.Builder(this)
            .setTitle(R.string.mtp_title)
            .setMessage(R.string.mtp_message)
            .setPositiveButton(R.string.mtp_restart_now, new DialogInterface.OnClickListener(){ public void onClick(DialogInterface d,int w){
                bg(new Runnable(){ public void run(){ SuResult r = runSu(SH + "mtp"); if(!r.ok){ toast(getString(R.string.mtp_failed, r.problem())); return; } runSu("svc power reboot || reboot"); }}); }})
            .setNegativeButton(R.string.mtp_restart_later, new DialogInterface.OnClickListener(){ public void onClick(DialogInterface d,int w){
                bg(new Runnable(){ public void run(){ SuResult r = runSu(SH + "mtp"); toast(r.ok ? getString(R.string.mtp_set) : getString(R.string.mtp_failed, r.problem())); ui.post(new Runnable(){ public void run(){ refresh(); }}); }}); }})
            .show();
    }

    Map<String,String> parse(String s){
        Map<String,String> m = new HashMap<String,String>();
        for(String line : s.split("\n")){ int i=line.indexOf('='); if(i>0) m.put(line.substring(0,i).trim(), line.substring(i+1).trim()); }
        return m;
    }
    String get(Map<String,String> m,String k,String d){ String v=m.get(k); return v==null||v.isEmpty()?d:v; }
    int pInt(String s){ try{ return Integer.parseInt(s.trim()); }catch(Exception e){ return 0; } }
}
