import javax.swing.JFileChooser;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.io.File;
public class FileSelector {
 public static String selectJavaFile() {
  JFileChooser chooser = new JFileChooser();
  chooser.setDialogTitle("LeakWatch - Select Java Source File");
  chooser.setFileFilter(new FileNameExtensionFilter("Java Source Files (*.java)", "java"));
  int result = chooser.showOpenDialog(null);
  if (result == JFileChooser.APPROVE_OPTION) {
   File file = chooser.getSelectedFile();
   if (file.exists() && file.isFile() && file.getName().endsWith(".java")) return file.getAbsolutePath();
   System.out.println("Please select a valid .java file.");
  }
  return null;
 }
}
