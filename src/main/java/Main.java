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
            else {
                System.out.println(command + ": command not found");
            }
        }
    }
}