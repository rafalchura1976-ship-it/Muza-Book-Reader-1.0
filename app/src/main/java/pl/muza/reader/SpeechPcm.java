package pl.muza.reader;

import java.io.*;

/** WAV reader and edge-only silence removal. Pure Java, no Android dependencies. */
final class SpeechPcm {
    final short[] samples; final int rate, channels;
    SpeechPcm(short[] samples,int rate,int channels){this.samples=samples;this.rate=rate;this.channels=channels;}
    static SpeechPcm read(File f)throws IOException {
        try(RandomAccessFile r=new RandomAccessFile(f,"r")){
            if(!tag(r).equals("RIFF"))throw new IOException("Brak RIFF");u32(r);if(!tag(r).equals("WAVE"))throw new IOException("Brak WAVE");
            int fmt=0,ch=0,rate=0,bits=0;long data=-1,size=0;
            while(r.getFilePointer()+8<=r.length()){
                String t=tag(r);long len=u32(r),at=r.getFilePointer();if(len>r.length()-at)throw new IOException("Niepełny WAV");
                if(t.equals("fmt ")&&len>=16){fmt=u16(r);ch=u16(r);rate=(int)u32(r);u32(r);u16(r);bits=u16(r);}
                if(t.equals("data")){data=at;size=len;}
                r.seek(Math.min(r.length(),at+len+(len&1)));
            }
            if(data<0||ch<1||ch>2||rate<8000||rate>96000||size>16_000_000L||!((fmt==1&&(bits==8||bits==16))||(fmt==3&&bits==32)))throw new IOException("Nieobsługiwany format WAV lektora");
            int bytes=bits/8;int count=(int)(size/bytes/ch)*ch;short[] s=new short[count];r.seek(data);byte[] raw=new byte[count*bytes];r.readFully(raw);
            for(int i=0,k=0;i<count;i++,k+=bytes){if(bits==8)s[i]=(short)(((raw[k]&255)-128)<<8);else if(bits==16)s[i]=(short)((raw[k]&255)|(raw[k+1]<<8));else{int v=(raw[k]&255)|((raw[k+1]&255)<<8)|((raw[k+2]&255)<<16)|(raw[k+3]<<24);float x=Float.intBitsToFloat(v);s[i]=(short)Math.round(Math.max(-1f,Math.min(1f,x))*32767);}}
            return new SpeechPcm(trim(s,rate,ch),rate,ch);
        }
    }
    static short[] trim(short[] s,int rate,int ch){
        int frames=s.length/ch;if(frames==0)return s;int peak=0;for(short v:s)peak=Math.max(peak,Math.abs((int)v));
        // Only very quiet edges; keep 5 ms margin around speech, never trim internal pauses.
        int threshold=Math.max(8,Math.min(100,peak/300));int a=0,b=frames;
        while(a<b&&!audible(s,a,ch,threshold))a++;while(b>a&&!audible(s,b-1,ch,threshold))b--;
        if(a==b)return new short[0];int margin=Math.max(1,rate/200);a=Math.max(0,a-margin);b=Math.min(frames,b+margin);
        return java.util.Arrays.copyOfRange(s,a*ch,b*ch);
    }
    private static boolean audible(short[] s,int frame,int ch,int threshold){for(int c=0;c<ch;c++)if(Math.abs((int)s[frame*ch+c])>threshold)return true;return false;}
    private static String tag(RandomAccessFile r)throws IOException{byte[] b=new byte[4];r.readFully(b);return new String(b,java.nio.charset.StandardCharsets.US_ASCII);}
    private static int u16(RandomAccessFile r)throws IOException{return r.readUnsignedByte()|(r.readUnsignedByte()<<8);}
    private static long u32(RandomAccessFile r)throws IOException{return (long)u16(r)|((long)u16(r)<<16);}
}
