package at.esoren.vystormestates;
import net.kyori.adventure.text.Component;
import org.bukkit.block.sign.SignSide;
import org.bukkit.event.block.SignChangeEvent;
import Vystorm.vystorm_core.compat.PlatformCompatInterface;
/** Keeps native Paper components and adapts Bukkit's legacy sign API. */
final class SignText {
 private SignText() {}
 static Component line(SignChangeEvent e,int index) {
  try{return e.line(index);}catch(NoSuchMethodError absent){
   String text=e.getLine(index);
   return text==null?null:net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().deserialize(text);
  }
 }
 static void line(PlatformCompatInterface platform,SignChangeEvent e,int index,Component value) {
  try{e.line(index,value);}catch(NoSuchMethodError absent){e.setLine(index,platform.legacy(value));}
 }
 static void line(PlatformCompatInterface platform,SignSide side,int index,Component value) {
  try{side.line(index,value);}catch(NoSuchMethodError absent){side.setLine(index,platform.legacy(value));}
 }
}
