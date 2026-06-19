import java.util.Scanner;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class Main {
    public static void main(String[] args) throws Exception {

        Scanner scanner = new Scanner(System.in);

        while (true) {

            System.out.print("$ ");

            String input = scanner.nextLine();

            String[] parts = input.split(" ");

            String command = parts[0];


            if (command.equals("exit")) {
                return;
            }


            else if (command.equals("echo")) {

                StringBuilder output = new StringBuilder();

                for (int i = 1; i < parts.length; i++) {

                    output.append(parts[i]);

                    if (i != parts.length - 1) {
                        output.append(" ");
                    }
                }

                System.out.println(output);
            }


            else if (command.equals("pwd")) {

                System.out.println(System.getProperty("user.dir"));
            }


            else if (command.equals("cd")) {

                String directory = parts[1];


                File currentDirectory =
                        new File(System.getProperty("user.dir"));


                File targetDirectory =
                        new File(currentDirectory, directory);


                if (targetDirectory.exists()
                        && targetDirectory.isDirectory()) {


                    System.setProperty(
                            "user.dir",
                            targetDirectory.getCanonicalPath()
                    );

                } 
                else {

                    System.out.println(
                            "cd: " 
                            + directory 
                            + ": No such file or directory"
                    );
                }
            }


            else if (command.equals("type")) {

                String typeCommand = parts[1];


                if (typeCommand.equals("echo") ||
                    typeCommand.equals("exit") ||
                    typeCommand.equals("type") ||
                    typeCommand.equals("pwd") ||
                    typeCommand.equals("cd")) {


                    System.out.println(
                            typeCommand 
                            + " is a shell builtin"
                    );
                }

                else {

                    String path = findExecutable(typeCommand);


                    if (path != null) {

                        System.out.println(
                                typeCommand 
                                + " is " 
                                + path
                        );
                    }

                    else {

                        System.out.println(
                                typeCommand 
                                + ": not found"
                        );
                    }
                }
            }


            else {

                String executablePath =
                        findExecutable(command);


                if (executablePath != null) {


                    List<String> commandArgs =
                            new ArrayList<>();


                    for (String part : parts) {
                        commandArgs.add(part);
                    }


                    ProcessBuilder pb =
                            new ProcessBuilder(commandArgs);


                    pb.inheritIO();


                    Process process =
                            pb.start();


                    process.waitFor();

                }

                else {

                    System.out.println(
                            input 
                            + ": command not found"
                    );
                }
            }
        }
    }


    private static String findExecutable(String command) {

        String path = System.getenv("PATH");


        if (path != null) {


            String[] directories =
                    path.split(File.pathSeparator);


            for (String directory : directories) {


                File file =
                        new File(directory, command);


                if (file.exists()
                        && file.canExecute()) {


                    return file.getPath();
                }
            }
        }


        return null;
    }
}