package clre20.zeroSentinel.sim;

/** 模擬用的方塊來源（世界副本或錄製檔快照） */
public interface BlockSource {
    /** 方塊狀態 ID；不知道（區塊沒載入）時回傳負數 */
    int block(int x, int y, int z);
}
