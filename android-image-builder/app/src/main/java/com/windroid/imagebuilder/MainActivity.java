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
    status.setText("Inspecting ISO structure…"); details.setText("");
    new Thread(()->{
      String out;
      try(ParcelFileDescriptor pfd=getContentResolver().openFileDescriptor(source,"r"); FileInputStream in=new FileInputStream(pfd.getFileDescriptor()); FileChannel ch=in.getChannel()){
        long size=ch.size(); long pvd=-1; ByteBuffer sec=ByteBuffer.allocate(2048);
        for(long lba=16;lba<64;lba++){ sec.clear(); if(ch.read(sec,lba*2048)!=2048)break; sec.flip(); int type=sec.get()&255; byte[] id=new byte[5]; sec.get(id); String ident=new String(id,java.nio.charset.StandardCharsets.US_ASCII); if("CD001".equals(ident)&&type==1){pvd=lba;break;} }
        if(pvd<0) throw new IOException("ISO9660 primary volume descriptor not found. This may be UDF-only or an unsupported image.");
        sec.clear(); ch.read(sec,pvd*2048); sec.flip(); sec.position(80); long volume=Integer.toUnsignedLong(sec.order(ByteOrder.LITTLE_ENDIAN).getInt()); sec.position(156); sec.order(ByteOrder.LITTLE_ENDIAN); int len=sec.get()&255; if(len<34)throw new IOException("Invalid root directory record"); sec.get(); long rootLba=Integer.toUnsignedLong(sec.getInt()); long rootSize=Integer.toUnsignedLong(sec.order(ByteOrder.LITTLE_ENDIAN).getInt());
        ArrayList<String> hits=new ArrayList<>(); walk(ch,rootLba,rootSize,"",hits,0);
        StringBuilder s=new StringBuilder(); s.append("File: ").append(displayName(source)).append("\nISO size: ").append(fmt(size)).append("\nVolume sectors: ").append(volume).append("\n\nWindows payload candidates:\n");
        if(hits.isEmpty())s.append("No install.wim / install.esd found in ISO9660 directory tree. Image may use UDF or an unusual layout.");
        else for(String h:hits)s.append("• ").append(h).append("\n");
        s.append("\nArchitecture verification: pending WIM metadata reader.\nComponent inventory: pending native WIM servicing engine.");
        out=s.toString();
      }catch(Exception e){out="Inspection failed: "+e.getMessage();}
      final String result=out; runOnUiThread(()->{status.setText("Inspection finished");details.setText(result);});
    }).start();
  }
  private void walk(FileChannel ch,long lba,long bytes,String path,List<String> hits,int depth)throws IOException{
    if(depth>12||bytes>64L*1024*1024)return; long pos=lba*2048,end=pos+bytes; ByteBuffer b=ByteBuffer.allocate(2048);
    while(pos<end){b.clear();int n=ch.read(b,pos);if(n<=0)break;b.flip();int off=0;while(off<n){int len=b.get(off)&255;if(len==0){off=2048;continue;}if(off+len>n||len<34)break;ByteBuffer r=b.duplicate().order(ByteOrder.LITTLE_ENDIAN);r.position(off);r.get();r.get();long childLba=Integer.toUnsignedLong(r.getInt());r.order(ByteOrder.LITTLE_ENDIAN);long childSize=Integer.toUnsignedLong(r.getInt());r.position(off+25);int flags=r.get()&255;r.get();int nameLen=r.get()&255;if(nameLen>0&&off+33+nameLen<=n){byte[] nb=new byte[nameLen];r.position(off+33);r.get(nb);String name=new String(nb,java.nio.charset.StandardCharsets.US_ASCII);if(name.equals("\0")||name.equals("\1")){}else{String clean=name.replaceAll(";[0-9]+$","");String full=path+"/"+clean;if(clean.equalsIgnoreCase("install.wim")||clean.equalsIgnoreCase("install.esd"))hits.add(full+" ("+fmt(childSize)+")");if((flags&2)!=0)walk(ch,childLba,childSize,full,hits,depth+1);}}off+=len;}pos+=2048;}
  }
  private String fmt(long n){if(n<0)return "unknown";return String.format(java.util.Locale.US,"%.2f GB",n/1073741824.0);}
}
