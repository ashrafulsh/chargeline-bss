import java.net.HttpURLConnection;
import java.net.URI;

public final class HealthProbe {

  public static void main(String[] args) throws Exception {
    for (String address : args) {
      var connection = (HttpURLConnection) URI.create(address).toURL().openConnection();
      connection.setConnectTimeout(2000);
      connection.setReadTimeout(2000);
      if (connection.getResponseCode() != 200) {
        System.exit(1);
      }
    }
  }
}
