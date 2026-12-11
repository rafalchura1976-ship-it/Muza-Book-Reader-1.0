package pl.muza.reader;

/** App-local high shelf at 3 kHz. Zero is bit-exact bypass. No system effects. */
final class SpeechTreble {
    private int rate, channels, db;
    private double b0,b1,b2,a1,a2;
    private double[] x1=new double[0],x2=new double[0],y1=new double[0],y2=new double[0];
    void apply(short[] pcm,int sampleRate,int ch,int requestedDb){
        int gain=Math.max(-18,Math.min(0,requestedDb));
        if(rate!=sampleRate||channels!=ch||gain!=db){
            rate=sampleRate;channels=ch;db=gain;
            x1=new double[ch];x2=new double[ch];y1=new double[ch];y2=new double[ch];
            if(gain!=0){
                double A=Math.pow(10,gain/40.0), w=2*Math.PI*Math.min(3000,rate*.35)/rate;
                double c=Math.cos(w), alpha=Math.sin(w)/Math.sqrt(2), t=2*Math.sqrt(A)*alpha;
                double a0=(A+1)-(A-1)*c+t;
                b0=A*((A+1)+(A-1)*c+t)/a0;
                b1=-2*A*((A-1)+(A+1)*c)/a0;
                b2=A*((A+1)+(A-1)*c-t)/a0;
                a1=2*((A-1)-(A+1)*c)/a0;
                a2=((A+1)-(A-1)*c-t)/a0;
            }
        }
        if(gain==0)return;
        for(int i=0;i<pcm.length;i++){
            int k=i%ch;double x=pcm[i], y=b0*x+b1*x1[k]+b2*x2[k]-a1*y1[k]-a2*y2[k];
            x2[k]=x1[k];x1[k]=x;y2[k]=y1[k];y1[k]=y;
            pcm[i]=(short)Math.max(-32768,Math.min(32767,Math.round(y)));
        }
    }
}
