package com.windroid.imagebuilder;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import android.graphics.Typeface;
import android.database.Cursor;
import android.provider.OpenableColumns;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import android.os.ParcelFileDescriptor;
import android.os.StatFs;
import java.security.MessageDigest;
import java.util.*;

public class MainActivity extends Activity {
  private TextView status, details;
  private Uri source;
  private static final int PICK_ISO=41;
  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    LinearLayout root=new LinearLayout(this); root.setOrientation(1); root.setPadding(28,32,28,24); root.setBackgroundColor(0xff101820);
    TextView title=new TextView(this); title.setText("Windows Image Builder"); title.setTextSize(25); title.setTypeface(null,Typeface.BOLD); title.setTextColor(0xffffffff);
    TextView sub=new TextView(this); sub.setText("Local ARM64 ISO inspection and safe image preparation"); sub.setTextSize(14); sub.setTextColor(0xffb9c7d5);
    Button pick=new Button(this); pick.setText("SELECT WINDOWS 11 ISO"); pick.setOnClickListener(v->pickIso());
    Button scan=new Button(this); scan.setText("INSPECT IMAGE"); scan.setOnClickListener(v->inspect());
    status=new TextView(this); status.setText("Select the ISO stored on this device. The original file is never modified."); status.setTextColor(0xffe8edf2); status.setTextSize(15); status.setPadding(0,24,0,12);
    details=new TextView(this); details.setTextColor(0xffb9c7d5); details.setTextSize(13);
    TextView note=new TextView(this); note.setText("\nBuild stage: ISO selection and structural inspection. Component removal and ISO reconstruction are not enabled in this alpha; they will only be enabled after the ARM64 servicing engine is integrated and verified. No files are changed."); note.setTextColor(0xffffcc80); note.setTextSize(13);
    root.addView(title); root.addView(sub); root.addView(pick); root.addView(scan); root.addView(status); root.addView(details); root.addView(note);
    setContentView(root);
  }
  private void pickIso(){ Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT); i.setType("application/octet-stream"); i.addCategory(Intent.CATEGORY_OPENABLE); startActivityForResult(i,PICK_ISO); }
  @Override protected void onActivityResult(int r,int c,Intent d){ super.onActivityResult(r,c,d); if(r==PICK_ISO&&c==RESULT_OK&&d!=null){ source=d.getData(); getContentResolver().takePersistableUriPermission(source,Intent.FLAG_GRANT_READ_URI_PERMISSION); status.setText("Selected: "+displayName(source)); details.setText(""); } }
  private String displayName(Uri u){ try(Cursor c=getContentResolver().query(u,null,null,null,null)){ if(c!=null&&c.moveToFirst()){int n=c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if(n>=0)return c.getString(n);} }catch(Exception ignored){} return u.getLastPathSegment(); }
  private void inspect(){
    if(source==null){status.setText("Select an ISO first.");return;}
    status.setText("Preparing a safe local working copy…"); details.setText("");
    new Thread(()->{
      File temp=null;
      try {
        String name=displayName(source);
        long expected=-1L;
        try(Cursor c=getContentResolver().query(source,new String[]{OpenableColumns.SIZE},null,null,null)){
          if(c!=null&&c.moveToFirst()){int ix=c.getColumnIndex(OpenableColumns.SIZE);if(ix>=0&&!c.isNull(ix))expected=c.getLong(ix);}
        }
        if(expected==0) throw new IOException("The selected ISO is empty.");
        File workspace=new File(getExternalFilesDir(null),"offline-image-builder");
        if(!workspace.exists()&&!workspace.mkdirs()) throw new IOException("Cannot create the private workspace.");
        long needed=expected>0?expected:8L*1024*1024*1024;
        StatFs fs=new StatFs(workspace.getAbsolutePath());
        if(fs.getAvailableBytes()<needed+512L*1024*1024) throw new IOException("Not enough free storage for a safe working copy. Keep the original ISO untouched and free at least the ISO size plus 512 MB.");
        String safe=name.replaceAll("[^A-Za-z0-9._-]","_");
        temp=new File(workspace,"source-"+safe+".partial");
        File target=new File(workspace,"source-"+safe);
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        long copied=0;
        try(InputStream in=getContentResolver().openInputStream(source)){
          if(in==null) throw new IOException("Android could not open the selected ISO.");
          try(BufferedInputStream bin=new BufferedInputStream(in,1024*1024);
              BufferedOutputStream out=new BufferedOutputStream(new FileOutputStream(temp),1024*1024)){
            byte[] buf=new byte[1024*1024]; int n;
            while((n=bin.read(buf))!=-1){out.write(buf,0,n);digest.update(buf,0,n);copied+=n;}
          }
        }
        if(copied==0 || (expected>0&&copied!=expected)) throw new IOException("The ISO copy is incomplete. Expected "+expected+" bytes; copied "+copied+".");
        StringBuilder hash=new StringBuilder(); for(byte b:digest.digest())hash.append(String.format(java.util.Locale.US,"%02x",b));
        WindowsIsoInspector.Report report=WindowsIsoInspector.INSTANCE.inspect(temp);
        File old=new File(workspace,target.getName()+".previous");
        if(target.exists()){if(old.exists())old.delete();if(!target.renameTo(old))throw new IOException("Could not preserve previous workspace copy.");}
        if(!temp.renameTo(target)){if(old.exists())old.renameTo(target);throw new IOException("Could not finalize the validated workspace copy.");}
        if(old.exists())old.delete();
        try(FileWriter w=new FileWriter(new File(workspace,target.getName()+".sha256"))){w.write(hash+"  "+target.getName()+"\n");}
        String result="Source: "+name+"\nWorking copy: "+target.getAbsolutePath()+"\nSize: "+fmt(copied)+"\nSHA-256: "+hash+"\n\n"+report.summary()+"\n\nOriginal ISO was not modified.";
        runOnUiThread(()->{status.setText("ISO copied, integrity-checked and inspected.");details.setText(result);});
      } catch(Exception e) {
        if(temp!=null)temp.delete();
        String error="Inspection failed: "+(e.getMessage()==null?e.toString():e.getMessage());
        runOnUiThread(()->{status.setText(error);details.setText("");});
      }
    }).start();
  }
  private void walk(FileChannel ch,long lba,long bytes,String path,List<String> hits,int depth)throws IOException{
    if(depth>12||bytes>64L*1024*1024)return; long pos=lba*2048,end=pos+bytes; ByteBuffer b=ByteBuffer.allocate(2048);
    while(pos<end){b.clear();int n=ch.read(b,pos);if(n<=0)break;b.flip();int off=0;while(off<n){int len=b.get(off)&255;if(len==0){off=2048;continue;}if(off+len>n||len<34)break;ByteBuffer r=b.duplicate().order(ByteOrder.LITTLE_ENDIAN);r.position(off);r.get();r.get();long childLba=Integer.toUnsignedLong(r.getInt());r.order(ByteOrder.LITTLE_ENDIAN);long childSize=Integer.toUnsignedLong(r.getInt());r.position(off+25);int flags=r.get()&255;r.get();int nameLen=r.get()&255;if(nameLen>0&&off+33+nameLen<=n){byte[] nb=new byte[nameLen];r.position(off+33);r.get(nb);String name=new String(nb,java.nio.charset.StandardCharsets.US_ASCII);if(name.equals("\0")||name.equals("\1")){}else{String clean=name.replaceAll(";[0-9]+$","");String full=path+"/"+clean;if(clean.equalsIgnoreCase("install.wim")||clean.equalsIgnoreCase("install.esd"))hits.add(full+" ("+fmt(childSize)+")");if((flags&2)!=0)walk(ch,childLba,childSize,full,hits,depth+1);}}off+=len;}pos+=2048;}
  }
  private String fmt(long n){if(n<0)return "unknown";return String.format(java.util.Locale.US,"%.2f GB",n/1073741824.0);}
}
