package pl.muza.reader;

import android.media.*;
import android.os.*;
import android.speech.tts.TextToSpeech;
import android.widget.Toast;
import java.io.*;
import java.util.ArrayDeque;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** One TTS producer, bounded look-ahead, one continuous PCM consumer. */
final class BufferedSpeech {
    private static final AtomicLong IDS=new AtomicLong();
    private static final int AHEAD=4;
    private final ReaderService owner; private final Handler main=new Handler(Looper.getMainLooper());
    private final android.content.SharedPreferences prefs;
    private final LinkedBlockingQueue<Item> queue=new LinkedBlockingQueue<>(AHEAD);
    private volatile boolean cancelled, eof; private volatile AudioTrack track;
    private final SpeechTreble treble=new SpeechTreble();
    private int cursor; private Item pending; private String pendingId;
    private final Thread worker;
    private static final class Item {
        final SpeechChunks.Part part; final File file;
        Item(SpeechChunks.Part p,File f){part=p;file=f;}
        void delete(){if(file!=null)file.delete();}
    }
    private static final class Marker {final long frame;final int pos;Marker(long f,int p){frame=f;pos=p;}}
    BufferedSpeech(ReaderService owner){this.owner=owner;cursor=owner.pos;prefs=owner.getSharedPreferences("reader",0);worker=new Thread(this::consume,"MuzaBufferedSpeech");}
    void start(){worker.start();request();}
    // All producer calls run on the Android main thread; BookText is only read here.
    private void request(){
        if(cancelled||eof||pending!=null)return;
        try{
            while(queue.remainingCapacity()>0&&!cancelled){
                if(cursor>=owner.book.length()){eof=true;return;}
                SpeechChunks.Part p=SpeechChunks.next(owner.book,cursor);if(p.end<=cursor)throw new IOException("Brak postępu podziału tekstu");cursor=p.end;
                if(p.text.isEmpty()){if(!queue.offer(new Item(p,null)))throw new IOException("Bufor pełny");continue;}
                File file=File.createTempFile("muza-speech-",".wav",owner.getCacheDir());pending=new Item(p,file);pendingId="pcm-"+IDS.incrementAndGet();
                owner.tts.setSpeechRate(Math.max(.8f,Math.min(1.7f,prefs.getFloat("speed",1f))));owner.tts.setPitch(prefs.getFloat("pitch",1f));
                Bundle b=new Bundle();b.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME,1f);
                if(owner.tts.synthesizeToFile(p.text,b,file,pendingId)==TextToSpeech.ERROR)throw new IOException("Synteza do pliku niedostępna");final String waiting=pendingId;main.postDelayed(()->{if(!cancelled&&waiting.equals(pendingId))fail(new IOException("Przekroczony czas syntezy"));},60000);return;
            }
        }catch(Exception e){fail(e);}
    }
    void done(String id){if(cancelled||pending==null||!id.equals(pendingId))return;Item item=pending;pending=null;pendingId=null;if(!queue.offer(item)){item.delete();fail(new IOException("Bufor pełny"));return;}request();}
    void error(String id){if(!cancelled&&id.equals(pendingId))fail(new IOException("Silnik TTS nie wygenerował dźwięku"));}
    void stop(){cancelled=true;main.removeCallbacksAndMessages(null); if(pending!=null){pending.delete();pending=null;pendingId=null;}Item i;while((i=queue.poll())!=null)i.delete();AudioTrack a=track;if(a!=null){try{a.pause();}catch(Exception ignored){}}worker.interrupt();}
    private void fail(Exception e){if(cancelled)return;main.post(()->{if(!cancelled){Toast.makeText(owner,"Odtwarzanie buforowane: "+e.getMessage()+". Możesz wyłączyć je w ustawieniach.",Toast.LENGTH_LONG).show();owner.bufferFailed(this);}});}
    private int delay(SpeechChunks.Gap gap){String k;int def;switch(gap){case COMMA:k="comma";def=150;break;case DOT:k="dot";def=200;break;case PARAGRAPH:k="paragraph";def=200;break;default:return 0;}return Math.max(0,Math.min(200,prefs.getInt(k,def)));}
    private final ArrayDeque<Marker> markers=new ArrayDeque<>();private long written,played,lastHead;private int rate,channels;
    private void progress(){AudioTrack a=track;if(a==null)return;long head=Integer.toUnsignedLong(a.getPlaybackHeadPosition());long delta=(head-lastHead)&0xffffffffL;lastHead=head; if(delta<=written-played)played+=delta; else if(delta<0x80000000L)played=written;while(!markers.isEmpty()&&markers.peek().frame<=played){int p=markers.remove().pos;main.post(()->{if(!cancelled)owner.bufferPosition(this,p);});}}
    private void drain() throws InterruptedException,IOException {long deadline=SystemClock.elapsedRealtime()+5000;long last=played;while(!cancelled&&played<written){progress();if(played!=last){last=played;deadline=SystemClock.elapsedRealtime()+5000;}if(SystemClock.elapsedRealtime()>deadline)throw new IOException("Zatrzymany strumień audio");Thread.sleep(8);}progress();}
    private void open(int r,int ch)throws Exception{
        if(track!=null&&rate==r&&channels==ch)return;
        if(track!=null){drain();closeTrack();}if(cancelled)return;
        rate=r;channels=ch;int mask=ch==1?AudioFormat.CHANNEL_OUT_MONO:AudioFormat.CHANNEL_OUT_STEREO;
        int min=AudioTrack.getMinBufferSize(r,mask,AudioFormat.ENCODING_PCM_16BIT);if(min<=0)throw new IOException("Nieobsługiwany format dźwięku");
        AudioTrack a=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).setAudioFormat(new AudioFormat.Builder().setSampleRate(r).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).setBufferSizeInBytes(Math.max(min,r*ch*2/10)).setTransferMode(AudioTrack.MODE_STREAM).build();
        track=a;written=played=lastHead=0;if(cancelled)return;if(a.getState()!=AudioTrack.STATE_INITIALIZED)throw new IOException("Nie można uruchomić audio");a.play();
    }
    private void closeTrack(){AudioTrack a=track;track=null;if(a!=null){try{a.pause();a.flush();}catch(Exception ignored){}try{a.release();}catch(Exception ignored){}}}
    private void write(short[] samples)throws Exception{
        int offset=0;long deadline=SystemClock.elapsedRealtime()+5000;while(!cancelled&&offset<samples.length){AudioTrack a=track;if(a==null)throw new IOException("Brak audio");int n=a.write(samples,offset,Math.min(samples.length-offset,Math.max(channels,rate*channels/25)),AudioTrack.WRITE_NON_BLOCKING);if(n<0)throw new IOException("AudioTrack: "+n);if(n%channels!=0)throw new IOException("Niepełna ramka audio");offset+=n;written+=n/channels;progress();if(n==0){if(SystemClock.elapsedRealtime()>deadline)throw new IOException("Brak postępu audio");Thread.sleep(5);}else deadline=SystemClock.elapsedRealtime()+5000;}
    }
    private void consume(){Item active=null;try{
        // Prebuffer at least two fragments to avoid the old onDone -> speak gap.
        while(!cancelled&&!eof&&queue.size()<2)Thread.sleep(15);
        while(!cancelled){
            active=queue.poll(15,TimeUnit.MILLISECONDS);if(active==null){progress();if(eof&&queue.isEmpty())break;continue;}
            main.post(this::request);SpeechChunks.Part p=active.part;
            if(active.file!=null){SpeechPcm pcm=SpeechPcm.read(active.file);active.delete();if(pcm.samples.length==0)throw new IOException("Lektor zwrócił ciszę");open(pcm.rate,pcm.channels);if(cancelled)break;treble.apply(pcm.samples,pcm.rate,pcm.channels,prefs.getInt("treble",0));write(pcm.samples);}
            if(track!=null&&!cancelled){int ms=delay(p.gap);if(ms>0)write(new short[(int)((long)rate*ms/1000)*channels]);if(!cancelled){markers.add(new Marker(written,p.end));progress();}}
            else if(!cancelled){int pEnd=p.end;main.post(()->{if(!cancelled)owner.bufferPosition(this,pEnd);});}
            active.delete();active=null;
        }
        if(!cancelled){if(track!=null)drain();if(!cancelled)main.post(()->{if(!cancelled)owner.bufferFinished(this);});}
    }catch(InterruptedException e){if(!cancelled)fail(e);}catch(Exception e){if(!cancelled)fail(e);}finally{if(active!=null)active.delete();closeTrack();}}
}
