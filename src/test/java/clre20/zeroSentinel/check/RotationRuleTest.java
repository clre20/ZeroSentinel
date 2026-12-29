package clre20.zeroSentinel.check;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 視角規則（1.18.0）：duplicate-rotation */
class RotationRuleTest {

    @Test
    void duplicateAndWrap() {
        PacketCheckState s = new PacketCheckState();
        long t = 1_000_000_000L;
        // 第一個（進服後）不判定
        assertNull(s.onRotation(10.0F, 5.0F, t, false));
        assertNull(s.onRotation(12.5F, 5.0F, t, false));
        assertEquals(PacketRule.DUPLICATE_ROTATION, s.onRotation(12.5F, 5.0F, t, false));
        // 大幅跳動不判定（Tweakeroo 放方塊時會這樣送）
        assertNull(s.onRotation(12.5F - 359.0F, 5.0F, t, false));
    }

    @Test
    void exemptAfterTeleportAndServerRotation() {
        PacketCheckState s = new PacketCheckState();
        long t = 1_000_000_000L;
        s.onRotation(10.0F, 5.0F, t, false);
        s.onTeleportSent(1);
        s.onTeleportConfirm(1);
        assertNull(s.onRotation(10.0F, 5.0F, t, false), "確認傳送後的第一個可能跟上一次相同");
        s.exemptRotation(t + 500_000_000L);
        assertNull(s.onRotation(400.0F, 5.0F, t + 100_000_000L, false), "伺服器剛設定視角");
        assertNull(s.onRotation(400.0F, 5.0F, t + 200_000_000L, true), "呼叫端豁免（騎乘等）");
        assertEquals(PacketRule.DUPLICATE_ROTATION, s.onRotation(400.0F, 5.0F, t + 900_000_000L, false));
    }
}
