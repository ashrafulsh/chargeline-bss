package dev.chargeline.platform.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.ExpectedCount.twice;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.FutureTask;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

class RoundTripsTest {

  private final RoundTrips trips = new RoundTrips();
  private final PreparedStatement prepared = mock(PreparedStatement.class);
  private final Statement plain = mock(Statement.class);
  private DataSource database;

  @BeforeEach
  void aDatabase() throws SQLException {
    DataSource source = mock(DataSource.class);
    Connection connection = mock(Connection.class);
    when(source.getConnection()).thenReturn(connection);
    when(connection.prepareStatement(anyString())).thenReturn(prepared);
    when(connection.createStatement()).thenReturn(plain);
    database = (DataSource) trips.postProcessAfterInitialization(source, "database");
  }

  @Test
  void everyExecutionCountsAndPreparingDoesNot() throws SQLException {
    int count =
        trips.during(
            () -> {
              try (Connection connection = database.getConnection();
                  PreparedStatement statement = connection.prepareStatement("select 1");
                  Statement other = connection.createStatement()) {
                statement.executeQuery();
                statement.executeUpdate();
                statement.addBatch();
                statement.addBatch();
                statement.executeBatch();
                other.execute("select 2");
              }
            });
    assertThat(count).isEqualTo(4);
    assertThat(trips.seen()).containsExactly("select 1", "select 1", "select 1", "select 2");
  }

  @Test
  void namingTheOperatorOfATransactionIsNotCounted() throws SQLException {
    assertThat(trips.during(() -> execute("select set_config('app.tenant_id', ?, true)"))).isZero();
  }

  @Test
  void eachMeasurementStartsAtZero() throws SQLException {
    trips.during(() -> execute("select 1"));
    assertThat(trips.during(() -> execute("select 2"))).isEqualTo(1);
  }

  @Test
  void aFailureOfTheDatabaseIsNotChanged() throws SQLException {
    SQLException refused = new SQLException("refused");
    when(prepared.execute()).thenThrow(refused);
    assertThatThrownBy(() -> trips.during(() -> execute("select 1"))).isSameAs(refused);
    assertThat(trips.seen()).containsExactly("select 1");
  }

  @Test
  void callsToOtherServicesCount() {
    RestClient.Builder builder = RestClient.builder();
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    server.expect(twice(), requestTo("http://other/things")).andRespond(withSuccess());
    trips.postProcessAfterInitialization(builder, "client");
    RestClient client = builder.build();
    int count =
        trips.during(
            () -> {
              client.get().uri("http://other/things").retrieve().toBodilessEntity();
              client.get().uri("http://other/things").retrieve().toBodilessEntity();
            });
    assertThat(count).isEqualTo(2);
    assertThat(trips.seen()).containsOnly("GET http://other/things");
  }

  @Test
  void aRequestServedMeanwhileCountsAndWorkInTheBackgroundDoesNot() throws Exception {
    trips.during(
        () -> {
          elsewhere(() -> execute("select 'background'"));
          elsewhere(
              () -> {
                RequestContextHolder.setRequestAttributes(mock(RequestAttributes.class));
                execute("select 'request'");
              });
        });
    assertThat(trips.seen()).containsExactly("select 'request'");
  }

  private static void elsewhere(RoundTrips.Work<SQLException> work) throws Exception {
    FutureTask<Void> task =
        new FutureTask<>(
            () -> {
              work.run();
              return null;
            });
    Thread.ofPlatform().start(task);
    task.get();
  }

  @Test
  void otherBeansStayAsTheyAre() {
    Object bean = new Object();
    assertThat(trips.postProcessAfterInitialization(bean, "bean")).isSameAs(bean);
  }

  private void execute(String sql) throws SQLException {
    try (Connection connection = database.getConnection();
        PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.execute();
    }
  }
}
