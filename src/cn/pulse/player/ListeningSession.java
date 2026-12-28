package cn.pulse.player;
/** Uses monotonic elapsed time, not media position, so seeks and pauses cannot inflate taste. */
public final class ListeningSession {
 public interface DeltaListener {void onDelta(long deltaMs,long wallMs);}
 private final ListeningHistory history;private final DeltaListener deltaListener;
 private PlayerService.Track track;private long last,total;private boolean active,credited;
 public ListeningSession(ListeningHistory h){this(h,null);}
 public ListeningSession(ListeningHistory h,DeltaListener dl){history=h;deltaListener=dl;}
 public void sample(PlayerService.Track current,boolean playing,long elapsed,long wall){
  PlayerService.Track cur=(current!=null && SleepMode.isAmbientSource(current.url))?null:current;
  if(track!=null && active && elapsed>=last){long delta=elapsed-last;if(delta>0){total+=delta;boolean qualify=!credited && total>=30000;history.record(track,delta,qualify,wall);if(deltaListener!=null)deltaListener.onDelta(delta,wall);if(qualify)credited=true;}}
  if(cur==null || track==null || !cur.url.equals(track.url)){total=0;credited=false;}
  track=cur;active=playing && cur!=null;last=elapsed;
 }
 public void end(long elapsed,long wall){sample(null,false,elapsed,wall);}
}
