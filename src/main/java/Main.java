import java.util.Scanner;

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

                if (typeCommand.equals("echo") ||
                    typeCommand.equals("exit") ||
                    typeCommand.equals("type")) {

                    System.out.println(typeCommand + " is a shell builtin");
                } 
                else {
                    System.out.println(typeCommand + ": not found");
                }
            } 
            else {
                System.out.println(command + ": command not found");
            }
        }
    }
}