package com.tixrush.payment;

import com.stripe.param.checkout.SessionCreateParams;
import com.stripe.param.checkout.SessionCreateParams.AllowedPaymentMethodType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The Stripe payment page's settings, checked without calling Stripe. */
class StripeGatewayTest {

    private static final PaymentGateway.CheckoutRequest REQUEST = new PaymentGateway.CheckoutRequest(
            UUID.fromString("3f2a9c1b-0000-4000-8000-000000000001"), "Neon Monsoon - CAT 1", "Axiata Arena",
            68800, 2, "myr", "https://tixrush.test/orders/x?paid=1", "https://tixrush.test/orders/x",
            Instant.parse("2027-01-01T00:30:00Z"), "checkout-x-1");

    @Test
    void offersCardFpxAndGrabPay_inRinggit() {
        List<AllowedPaymentMethodType> methods = StripeGateway.parseMethods(List.of("card", "fpx", "grabpay"));

        SessionCreateParams params = StripeGateway.params(REQUEST, methods);

        assertThat(params.getAllowedPaymentMethodTypes())
                .containsExactly(AllowedPaymentMethodType.CARD, AllowedPaymentMethodType.FPX, AllowedPaymentMethodType.GRABPAY);
        var price = params.getLineItems().getFirst().getPriceData();
        assertThat(price.getCurrency()).isEqualTo("myr");
        assertThat(price.getUnitAmount()).isEqualTo(68800L); // RM 688.00, in sen
        assertThat(params.getLineItems().getFirst().getQuantity()).isEqualTo(2L);
        assertThat(params.getClientReferenceId()).isEqualTo(REQUEST.reservationId().toString());
        assertThat(params.getExpiresAt()).isEqualTo(REQUEST.expiresAt().getEpochSecond());
    }

    @Test
    void namesAreForgiving_butATypoStopsTheApp() {
        assertThat(StripeGateway.parseMethods(List.of(" Card", "FPX ", "", "card")))
                .containsExactly(AllowedPaymentMethodType.CARD, AllowedPaymentMethodType.FPX);
        assertThatThrownBy(() -> StripeGateway.parseMethods(List.of("card", "grab-pay")))
                .hasMessageContaining("grab-pay");
    }

    @Test
    void anEmptyList_letsTheStripeDashboardDecide() {
        assertThat(StripeGateway.params(REQUEST, List.of()).getAllowedPaymentMethodTypes()).isNull();
    }
}
