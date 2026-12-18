import com.huanhren.deltaharmonica.playback.*;
class TimingBench {
 public static void main(String[] args){
 var meter=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
 var prep=PlaybackPreparation.INSTANCE;
 var t=new ActualTiming(12L,150L,0L,120L,"ok");
 for(int r=0;r<6;r++){
 prep.clearCompletedHistory();
 long bytes=meter.getCurrentThreadAllocatedBytes(),start=System.nanoTime();
 for(int i=0;i<10000;i++)prep.recordTiming$app(i,t);
 System.out.printf("%d %.2f ms %.3f MiB%n",r,(System.nanoTime()-start)/1e6,(meter.getCurrentThreadAllocatedBytes()-bytes)/1048576.);
 }
 }
}
