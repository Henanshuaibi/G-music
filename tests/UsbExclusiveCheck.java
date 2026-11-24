package cn.pulse.player;
import android.media.AudioFormat;
/** Pure checks for choosing the bit-perfect USB format; real DAC output still needs a device test. */
public final class UsbExclusiveCheck {
 private static void expect(boolean ok,String what){if(!ok)throw new AssertionError(what);}
 public static void main(String[] args){
  int P16=AudioFormat.ENCODING_PCM_16BIT,P24=AudioFormat.ENCODING_PCM_24BIT_PACKED,F=AudioFormat.ENCODING_PCM_FLOAT;
  int[][] dac={{48000,P24,2},{44100,P24,2},{44100,P16,2},{96000,P16,2},{192000,F,2}};
  expect(UsbExclusive.pick(dac,44100)==2,"44.1k song picks 44.1k/16bit");
  expect(UsbExclusive.pick(dac,96000)==3,"96k song picks 96k");
  expect(UsbExclusive.pick(dac,192000)==4,"192k song picks 192k even without 16bit");
  expect(UsbExclusive.pick(dac,88200)==3,"88.2k song falls back to nearest 96k");
  expect(UsbExclusive.pick(dac,0)==2 || UsbExclusive.pick(dac,0)==3,"unknown rate prefers 16bit stereo");
  expect(UsbExclusive.pick(new int[0][],44100)==-1,"no candidates");
  expect(UsbExclusive.pick(new int[][]{{48000,P16,1},{48000,P16,2}},48000)==1,"prefers stereo");
  expect(UsbExclusive.formatName(44100,P16,2).equals("44.1kHz / 16bit / 立体声"),"format name 44.1");
  expect(UsbExclusive.formatName(96000,P24,2).equals("96kHz / 24bit / 立体声"),"format name 96");
  expect(UsbExclusive.isUsb(android.media.AudioDeviceInfo.TYPE_USB_DEVICE) && UsbExclusive.isUsb(android.media.AudioDeviceInfo.TYPE_USB_HEADSET) && !UsbExclusive.isUsb(android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES),"usb device types");
  System.out.println("UsbExclusiveCheck OK");
 }
}
