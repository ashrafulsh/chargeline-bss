package dev.chargeline.spike.tmf;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonInclude.Include;
import dev.chargeline.spike.tmf.order.ProductFVO;
import dev.chargeline.spike.tmf.order.ProductOrderFVO;
import dev.chargeline.spike.tmf.order.ProductRefFVO;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class OrderRoundTripTest {

  private final JsonMapper mapper =
      JsonMapper.builder()
          .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(Include.NON_EMPTY))
          .build();

  @Test
  void sampleOrderSurvivesReadAndWrite() throws IOException {
    JsonNode sent = mapper.readTree(new ClassPathResource("order.json").getContentAsByteArray());

    ProductOrderFVO read = mapper.treeToValue(sent, ProductOrderFVO.class);

    assertThat(read.getProductOrderItem().getFirst().getProduct()).isInstanceOf(ProductFVO.class);
    assertThat(read.getProductOrderItem().getLast().getProduct()).isInstanceOf(ProductRefFVO.class);
    assertThat(mapper.readTree(mapper.writeValueAsBytes(read))).isEqualTo(sent);
  }
}
