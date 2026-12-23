import java.net.HttpURLConnection;
import java.net.URI;

public final class HealthProbe {

  public static void main(String[] args) throws Exception {
    var connection = (HttpURLConnection) URI.create(args[0]).toURL().openConnection();
    connection.setConnectTimeout(2000);
    connection.setReadTimeout(2000);
    System.exit(connection.getResponseCode() == 200 ? 0 : 1);
  }
}
