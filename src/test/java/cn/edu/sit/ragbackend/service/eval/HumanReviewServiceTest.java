package cn.edu.sit.ragbackend.service.eval;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class HumanReviewServiceTest {

    @Test
    void calculatesCohenKappaAfterRemovingChanceAgreement() {
        Double kappa = HumanReviewService.cohenKappa(15, 10, 2, 1, 2);

        assertEquals(0.4444, kappa, 0.0001);
    }

    @Test
    void returnsNullKappaWhenBothSidesHaveNoVariance() {
        assertNull(HumanReviewService.cohenKappa(5, 5, 0, 0, 0));
    }
}
