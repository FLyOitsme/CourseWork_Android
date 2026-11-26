import java.net.HttpURLConnection;
import java.net.URI;

public final class Healthcheck {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) System.exit(2);
        HttpURLConnection connection = (HttpURLConnection) URI.create(args[0]).toURL().openConnection();
        connection.setConnectTimeout(2000);
        connection.setReadTimeout(2000);
        try {
            if (connection.getResponseCode() != 200) System.exit(1);
        } finally {
            connection.disconnect();
        }
    }
}
