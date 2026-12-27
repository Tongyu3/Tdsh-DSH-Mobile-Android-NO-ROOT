package com.dshmobile.probe;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 「悬浮球图标」选择页：**纯色球** 4 个 + **uu 投稿图** 30 张，点一下立刻生效。
 *
 * <p>和「桌面图标」那页长得像，但轻得多：换悬浮球图标**不需要重启 App**
 * （那页要重启，因为走的是 activity-alias 组件切换）。
 *
 * <p>缩略图直接用 {@code setImageResource(resId)}：这里只是给人挑图的小预览，
 * 就算某个资源解析成自适应图标也看得出是哪张；真正贴到球上的是
 * {@link BallView#loadIcon} 那条路（按具体密度目录取真位图）。
 */
public class BallIconActivity extends Activity {

    

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        displayedRevision=PetSkin.revision();
        // 跟随 DSH 主题：必须在建任何 View 之前设定，
        // 否则会拿到上一个页面留下的颜色。
        Ui.applyTheme(this);
        Ui.applySystemBars(this);

        int pad = Ui.dp(this, 16);
        LinearLayout root=InnerSettings.page(this,"桌宠形象");
        LinearLayout pets=InnerSettings.group(root,null);
        String skin=PetSkin.style(this);
        TextView heading=InnerSettings.label(this,"大肥鱼"+(PetSkin.FISH.equals(skin)?" · 使用中":""),16,Ui.TEXT);
        heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        heading.setPadding(pad,pad,pad,Ui.dp(this,8));
        pets.addView(heading);
        poseStrip(pets,PetSkin.FISH);
        TextView choose=Ui.button(this,PetSkin.FISH.equals(skin)?"已选择大肥鱼":"使用大肥鱼",true,
                v->chooseSkin(PetSkin.FISH));
        choose.setEnabled(!PetSkin.FISH.equals(skin));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(pad,Ui.dp(this,10),pad,pad);
        pets.addView(choose,lp);
        LinearLayout custom=InnerSettings.group(root,PetSkin.USER.equals(skin)?"自定义 · 使用中":"自定义");
        if(PetSkin.any(this)) {
            poseStrip(custom,PetSkin.USER);
            if(!PetSkin.USER.equals(skin)) InnerSettings.row(custom,"▶",InnerSettings.mint(),
                    "使用我的桌宠",null,v->chooseSkin(PetSkin.USER));
        }
        InnerSettings.row(custom,"🖼",InnerSettings.blue(),"通用图片",
                PetSkin.has(this,0)?"已导入 · 点击管理":"一张图片可用于全部状态",v->editPose(0));
        for(int i=1;i<4;i++){
            final int slot=i;
            InnerSettings.row(custom,"◐",InnerSettings.blue(),PetSkin.LABELS[i]+"时",
                    PetSkin.has(this,i)?"已单独设置":PetSkin.has(this,0)?"使用通用图片":"使用大肥鱼",v->editPose(slot));
        }
        TextView tip=Ui.hint(this,"建议使用透明 PNG。图片仅保存在本机，导入后自动使用。");
        tip.setPadding(Ui.dp(this,5),Ui.dp(this,10),Ui.dp(this,5),pad);
        root.addView(tip);
        TextView classic=InnerSettings.label(this,"经典图标"+(PetSkin.OLD.equals(skin)?" · 使用中":""),16,Ui.TEXT);
        classic.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(classic);
        final BallIcon.Option cur = BallIcon.current(this);
        String lastGroup = null;
        LinearLayout row = null;
        int inRow = 0;
        for (BallIcon.Option o : BallIcon.all()) {
            if (!o.group.equals(lastGroup)) {
                lastGroup = o.group;
                row = null;
                inRow = 0;
                TextView h = new TextView(this);
                h.setText(o.group);
                h.setTextSize(13f);
                h.setTextColor(Ui.SUB);
                h.setPadding(0, pad, 0, pad / 2);
                root.addView(h);
            }
            if (row == null) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setWeightSum(Ui.columns(this));
                root.addView(row);
                inRow = 0;
            }
            row.addView(buildCell(o, cur));
            if (++inRow % Ui.columns(this) == 0) row = null;
        }

    }

    private static final int PICK_POSE=5200;
    private int displayedRevision;
    private boolean importing;
    @Override protected void onResume(){
        super.onResume();
        if(displayedRevision!=PetSkin.revision()&&!importing)recreate();
    }

    private void poseStrip(LinearLayout box,String skin) {
        LinearLayout strip=new LinearLayout(this);
        int space=Ui.dp(this,6);
        strip.setPadding(space,space,space,space);
        for(int i=0;i<4;i++) {
            LinearLayout cell=InnerSettings.column(this);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView iv=new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            cell.addView(iv,-1,Ui.dp(this,88));
            PetSkin.load(this,skin,i,bitmap->{
                if(!isDestroyed()&&!isFinishing())iv.setImageBitmap(bitmap);
            });
            TextView label=InnerSettings.label(this,PetSkin.LABELS[i],12,Ui.SUB);
            label.setPadding(0,space,0,0);
            cell.addView(label);
            strip.addView(cell,new LinearLayout.LayoutParams(0,-2,1));
        }
        box.addView(strip,-1,-2);
    }
    private void chooseSkin(String skin) {
        if(importing)return;
        PetSkin.select(this,skin);
        recreate();
    }
    private void editPose(int slot){
        if(importing)return;
        String title=slot==0?"通用图片":PetSkin.LABELS[slot]+"时";
        if(!PetSkin.has(this,slot)){pickPose(slot);return;}
        Panels.alert(this).setTitle(title)
                .setItems(new String[]{"替换图片","移除本机副本"},(dialog,which)->{
                    if(which==0)pickPose(slot);
                    else Panels.alert(this).setTitle("移除"+title+"的图片？")
                            .setMessage("原图会保留。没有单独设置的状态将使用通用图片或大肥鱼。")
                            .setNegativeButton("取消",null)
                            .setPositiveButton("移除",(d,w)->{
                                importing=true;
                                PetSkin.clear(this,slot,()->finished(null));
                            }).show();
                }).show();
    }
    private void pickPose(int slot) {
        android.content.Intent open=new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("image/*");
        try {startActivityForResult(open,PICK_POSE+slot);}
        catch(android.content.ActivityNotFoundException e){Toast.makeText(this,"找不到图片选择器",Toast.LENGTH_SHORT).show();}
    }
    @Override protected void onActivityResult(int request,int result,android.content.Intent data){
        super.onActivityResult(request,result,data);
        if(request<PICK_POSE||request>=PICK_POSE+4||result!=RESULT_OK||data==null||importing)return;
        importing=true;
        PetSkin.importImage(this,data.getData(),request-PICK_POSE,this::finished);
    }
    private void finished(String error){
        importing=false;
        if(isFinishing()||isDestroyed())return;
        if(error==null)recreate();
        else Toast.makeText(this,error,Toast.LENGTH_LONG).show();
    }

    private View buildCell(final BallIcon.Option o, BallIcon.Option cur) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        int margin = Ui.dp(this,3);
        lp.setMargins(margin,margin,margin,margin);
        cell.setLayoutParams(lp);
        int p = Ui.dp(this, 4);
        cell.setPadding(p, Ui.dp(this, 8), p, Ui.dp(this, 8));

        boolean selected = !PetSkin.pet(this) && o.id.equals(cur.id);
        cell.setSelected(selected);
        cell.setBackground(Ui.round(selected ? Ui.selectedFill() : Ui.CARD,
                selected ? Ui.ACCENT : 0x00000000, 22, this));

        ImageView iv = new ImageView(this);
        /*
         * 预览也走 BallView.loadIcon 那条解码路径（decodeResource），
         * 不用 setImageResource —— 后者会把自适应图标之类的资源也画进来，
         * 于是"预览里能看到、贴到球上是黑的"这种不一致又会出现。
         * 解不出来就留空白格，不画错误的东西。
         */
        android.graphics.Bitmap b = BallView.loadIcon(this, o);
        if (b != null) iv.setImageBitmap(b);
        int size = Ui.dp(this, 52);
        iv.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        cell.addView(iv);

        TextView label = new TextView(this);
        label.setText(o.label);
        label.setTextSize(11f);
        label.setTextColor(selected ? Ui.TEXT : Ui.SUB);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, p, 0, 0);
        label.setMinLines(2);
        label.setPadding(0,Ui.dp(this,6),0,0);
        cell.addView(label);

        Ui.press(cell,22);
        cell.setOnClickListener(v -> {
            if(importing)return;
            BallIcon.set(this, o.id);
            Toast.makeText(this, "已换成「" + o.label + "」", Toast.LENGTH_SHORT).show();
            PetSkin.select(this,PetSkin.OLD);
            recreate();
        });
        return cell;
    }
}
