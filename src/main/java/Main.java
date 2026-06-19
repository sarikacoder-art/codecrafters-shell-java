import java.util.Scanner;
import java.io.File;

public class Main {
    public static void main(String[] args) throws Exception {

        Scanner scanner = new Scanner(System.in);

        while (true) {
            System.out.print("$ ");

            String command = scanner.nextLine();

            if (command.equals("exit")) {
                return;
            }

            if (command.startsWith("echo ")) {
                String output = command.substring(5);
                System.out.println(output);
            }

            else if (command.startsWith("type ")) {
                String typeCommand = command.substring(5);

                // Check builtins
                if (typeCommand.equals("echo") ||
                    typeCommand.equals("exit") ||
                    typeCommand.equals("type")) {

                    System.out.println(typeCommand + " is a shell builtin");
                }

                else {
                    boolean found = false;

                    String path = System.getenv("PATH");

                    if (path != null) {
                        String[] directories = path.split(File.pathSeparator);

                        for (String directory : directories) {

                            File file = new File(directory, typeCommand);

                            if (file.exists() && file.canExecute()) {
                                System.out.println(typeCommand + " is " + file.getPath());
                                found = true;
                                break;
                            }
                        }
                    }

                    if (!found) {
                        System.out.println(typeCommand + ": not found");
                    }
                }
            }

            else {
                System.out.println(command + ": command not found");
            }
        }
    }
}