package com.zx.dac;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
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

/* The controller reports live device state. Never infer mode from the last tap. */
public class MainActivity extends Activity {

    static final String SH = "sh /data/local/tmp/usb-dac.sh ";

    final Handler ui = new Handler(Looper.getMainLooper());
    final MainActivity self = this;
    TextView chargeLabel;
    Button chargeBtn;
    boolean chargeSupported;
    int chargeStop, chargeResume;
    Button refreshBtn;
    String mode = "?";
    /* Highest Sony hardware index the host slider may reach. Applied by
     * usb-dac.sh the next time DAC mode starts, not to the running stream. */
    Button maxVolBtn;
    TextView maxVolLabel;
    int maxVolLimit = 120, maxVol;

    int dp(int v){ return (int)(v * getResources().getDisplayMetrics().density); }

    private static final int INK = 0xff152824, MUTED = 0xff536964, GREEN = 0xff006954;
    private final StreamReadings readings = new StreamReadings();
    private final Button[] tabs = new Button[3];
    private final String[] modes = {"DAC","BT","MTP"};
    private final int[] titles = {R.string.btn_dac,R.string.btn_bt,R.string.btn_mtp};
    private final int[] icons = {R.drawable.ic_usb,R.drawable.ic_bluetooth,R.drawable.ic_normal};
    private TextView state, device, codec, sample, bitrate, details, hint, boot;
    private Button pairBtn;
    private LinearLayout settings;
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
    Button action(int title){
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(title);
        b.setTextSize(13);
        b.setTextColor(GREEN);
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setMinHeight(dp(42)); b.setMinimumHeight(dp(42));
        b.setPadding(dp(12),0,dp(12),0);
        b.setStateListAnimator(null);
        b.setBackground(rounded(0xffe4f2ec,10));
        return b;
    }
    TextView metric(LinearLayout parent, int title, float weight){
        LinearLayout l = vertical();
        TextView h = text(12,0xffadcbc2,false);
        h.setText(title);
        l.addView(h);
        TextView v = text(16,Color.WHITE,true);
        v.setText("—"); v.setSingleLine();
        v.setAutoSizeTextTypeUniformWithConfiguration(10,16,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        l.addView(v,new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,dp(28)));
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

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        int paper=0xfff2f6f4;
        getWindow().setStatusBarColor(paper);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        LinearLayout root = vertical();
        root.setPadding(dp(16),dp(12),dp(16),dp(18));
        LinearLayout head = row();
        TextView title = text(25,INK,true);
        title.setText("ZX DAC");
        head.addView(title,flex());
        refreshBtn = action(R.string.btn_refresh);
        refreshBtn.setBackground(rounded(paper,8));
        refreshBtn.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_refresh,0,0,0);
        refreshBtn.setCompoundDrawablePadding(dp(5));
        refreshBtn.setOnClickListener(v -> refresh());
        head.addView(refreshBtn);
        root.addView(head);
        LinearLayout bar = row();
        bar.setPadding(dp(4),dp(4),dp(4),dp(4));
        bar.setBackground(rounded(0xffe2ebe6,16));
        for (int i=0;i<3;i++){
            final int target=i;
            Button tab=action(titles[i]);
            tab.setPadding(0,dp(8),0,dp(8));
            tab.setCompoundDrawablePadding(dp(3));
            tab.setOnClickListener(v -> select(target,false));
            tabs[i]=tab;
            bar.addView(tab,flex());
        }
        root.addView(bar,lp(dp(12)));
        paintTabs();

        LinearLayout panel=vertical();
        panel.setBackground(rounded(0xff102e2b,18));
        panel.setPadding(dp(17),dp(16),dp(17),dp(16));
        state=text(13,0xff88e6bf,true);
        state.setText(R.string.status_reading);
        panel.addView(state);
        device=text(22,Color.WHITE,true);
        device.setMaxLines(2);
        device.setEllipsize(android.text.TextUtils.TruncateAt.END);
        device.setText("—");
        panel.addView(device,lp(dp(4)));
        rule(panel,0xff33534c,14);
        LinearLayout values=row();
        codec=metric(values,R.string.metric_codec,0.82f);
        sample=metric(values,R.string.metric_rate,1.05f);
        bitrate=metric(values,R.string.metric_bps,1.1f);
        panel.addView(values,lp(dp(13)));
        details=text(12,0xffc4dcd4,false);
        panel.addView(details,lp(dp(9)));
        root.addView(panel,lp(dp(14)));
        hint=text(13,MUTED,false);
        hint.setLineSpacing(dp(2),1f);
        root.addView(hint,lp(dp(10)));
        pairBtn=action(R.string.btn_pair);
        pairBtn.setVisibility(View.GONE);
        pairBtn.setOnClickListener(v -> select(1,true));
        root.addView(pairBtn,lp(dp(10)));
        settings=vertical();
        settings.setPadding(dp(14),dp(12),dp(14),dp(12));
        settings.setBackground(rounded(Color.WHITE,16));
        TextView caption=text(14,INK,true);
        caption.setText(R.string.usb_settings);
        settings.addView(caption);
        LinearLayout volumeRow=row();
        maxVolLabel=text(14,INK,false);
        maxVolLabel.setPadding(0,0,dp(5),0);
        volumeRow.addView(maxVolLabel,flex());
        maxVolBtn=action(R.string.maxvol_edit);
        maxVolBtn.setOnClickListener(v -> editMaxVol());
        volumeRow.addView(maxVolBtn);
        settings.addView(volumeRow,lp(dp(8)));
        rule(settings,0xffe6eeea,10);
        LinearLayout chargeRow=row();
        chargeLabel=text(13,MUTED,false);
        chargeLabel.setPadding(0,0,dp(4),0);
        chargeRow.addView(chargeLabel,flex());
        chargeBtn=action(R.string.charge_title);
        chargeBtn.setOnClickListener(v -> editCharge());
        chargeRow.addView(chargeBtn);
        settings.addView(chargeRow,lp(dp(10)));
        root.addView(settings,lp(dp(14)));
        boot=text(12,MUTED,false);
        boot.setGravity(Gravity.CENTER);
        root.addView(boot,lp(dp(12)));
        ScrollView scroll=new ScrollView(this);
        scroll.setBackgroundColor(paper);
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
            tab.setBackground(rounded(selected ? GREEN : Color.TRANSPARENT,12));
            android.graphics.drawable.Drawable icon=getDrawable(icons[i]).mutate();
            icon.setTint(color);
            tab.setCompoundDrawablesWithIntrinsicBounds(null,icon,null,null);
        }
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
        for(int i=0;i<tabs.length;i++) tabs[i].setEnabled(on && !modes[i].equals(mode));
        pairBtn.setEnabled(on);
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
                beginAction();
                bg(() -> {
                    SuResult result = runSu(SH + "chargelimit " + args);
                    if (!result.ok) toast(getString(R.string.charge_failed, result.problem()));
                    ui.post(this::refresh);
                });
            }).show();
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
        state.setText(R.string.status_reading);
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
                refreshBtn.setEnabled(true);
                state.setText(R.string.state_error);
                clearMetrics();
                device.setText("—");
                pairBtn.setVisibility(View.GONE);
                hint.setText(message.contains("usage:") ? getString(R.string.update_script)
                        : getString(R.string.status_no_root,message));
            });
        });
    }
    void clearMetrics(){
        codec.setText("—"); sample.setText("—"); bitrate.setText("—");
        details.setText(""); boot.setText("");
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
            hint.setText(R.string.usb_hint);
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
            details.setText("1".equals(m.get("BTPAIR")) ? R.string.pair_open : R.string.pair_closed);
            hint.setText(R.string.bt_hint);
        }else{
            device.setText(R.string.normal_device);
            details.setText(R.string.btn_mtp);
            hint.setText(R.string.normal_hint);
        }
        state.setText("●  "+getString(!dac && !bt ? R.string.state_normal :
                playing ? (dac ? R.string.state_receive : R.string.state_play) : !connected ? R.string.state_wait :
                bt && hz>0 ? R.string.state_paused : R.string.state_idle));
        codec.setText(format);
        sample.setText(hz>0 ? fmtRate(hz) : "—");
        bitrate.setText(StreamReadings.bitrate(bps));
        pairBtn.setVisibility(bt && !"1".equals(m.get("BTPAIR")) ? View.VISIBLE : View.GONE);
        boot.setText(getString("1".equals(m.get("AUTOSTART")) ? R.string.boot_usb : R.string.boot_normal)
                + (dac || bt ? "\n"+getString(R.string.info_bitrate) : ""));
        int lim=pInt(get(m,"MAXVOLLIMIT","120"));
        if(lim>=1 && lim<=120) maxVolLimit=lim;
        maxVol=Math.max(1,Math.min(maxVolLimit,pInt(get(m,"MAXVOL","100"))));
        int active=pInt(get(m,"MAXVOLACTIVE","0"));
        String ceiling=volumeCeiling(maxVol);
        if(dac && active>0 && active!=maxVol) ceiling+="\n"+getString(R.string.maxvol_active,active);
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
            state.setText(getString(R.string.switching,getString(titles[target])));
            clearMetrics();
            String arg=pair ? "pair" : new String[]{"usb","bt","normal"}[target];
            bg(() -> {
                SuResult result=runSu(SH+"select "+arg);
                ui.post(() -> {
                    refresh();
                    if(!result.ok && visible && !isFinishing())
                        new AlertDialog.Builder(this).setTitle(R.string.switch_error)
                            .setMessage(result.problem()).setPositiveButton(android.R.string.ok,null).show();
                });
            });
        };
        if(target==1 && (radio || pair && peerConnected)){
            new AlertDialog.Builder(this).setTitle(titles[target])
                .setMessage(pair ? R.string.pair_prompt : R.string.radio_prompt)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok,(d,w)->apply.run()).show();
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
