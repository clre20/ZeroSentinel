# ZeroSentinel

ZeroSentinel 是一款專為 Paper (Minecraft 26.3+) 伺服器設計的反作弊插件，目標是「誤判最低、準確度最高」。目前提供封包錄製回放、事件與錯誤碼系統、信用點數、分級處罰，以及「客戶端回報異常」、防崩服與異常封包、Timer 加速等檢查；其餘作弊檢查會在後續版本陸續加入。


> **版本檢查提示**：若伺服器有安裝 [HttpHub](https://github.com/clre20/HttpHub)，本插件自動由 HttpHub 集中處理版本檢查與管理員登入通知，避免各插件自開連線與背景執行緒。

## 功能特性

* **客戶端回報異常 / 客戶端無回應**：
  * 正常的 Java 版客戶端（1.9～26.x）不論是否在掛機，每秒都會送出移動或 tick 結束封包。
  * 超過 10 秒沒有、但**同時還在聊天、下指令、點擊或攻擊**：判定為異常（機器人或凍結位置的外掛），走完整處罰流程。
  * 超過 60 秒沒有、**也沒有任何操作**：判定為客戶端卡住，不扣信用、不警告，直接請玩家重新進入。
  * 進服、切換世界、重生後 15 秒內，死亡期間，以及伺服器整體停頓後 5 秒內都不檢查；基岩版預設不檢查。
  * 已用 160 多份真實錄製回放驗證，正常玩家 0 誤判。
* **防崩服與異常封包檢查**：
  * 防崩服：座標為 NaN 或超出世界、手持格越界、鐵砧名稱 / Tab 補全 / 插件訊息 / 書本 / 告示牌內容超過上限。預設直接擋下封包、警告並扣信用，30 秒內累積 3 次踢出。
  * 異常封包：視角超出範圍、確認不存在的傳送、沒有權限卻回報飛行、非創造模式送出創造物品欄、攻擊或互動自己。預設警告並扣信用，不會因次數踢出。
  * 重複送出疾跑狀態、視角沒變卻送出視角（1.18.0，騎乘中不檢查）：只通知管理員。
  * 每條規則的處理（只通知 / 警告 / 踢出）都能在 `checks.packets.actions` 調整，或在 `checks.packets.disabled` 關閉。
  * 基岩版一律只通知（封包由 Geyser 產生），防崩服的封包照樣擋下；異常封包類預設不檢查基岩版。
  * 正式服兩週觀察：所有正常玩家 0 次觸發（只抓到合法模組的規則已在 1.3.0 移除）。
  * 座標 NaN、過大的書本與告示牌，Paper 本身也會直接拒絕並斷線；經 ViaVersion 連入的舊版客戶端在非創造模式時，創造物品欄封包會被 ViaVersion 丟掉。ZeroSentinel 負責其餘情況並留下事件紀錄。
* **Timer 加速檢查（實驗中，只通知管理員）**：
  * 客戶端每個遊戲 tick 結束都會回報，累計起來的時間不可能比真實時間快；快超過 1 秒就判定為加速。
  * 以 PING 回應作為客戶端時鐘，網路或伺服器停頓後封包一次湧入不會被當成加速；客戶端卡頓後補跑的 tick 也不會。伺服器停頓、進服、切換世界、重生後的寬限時間內不檢查。
  * 只檢查 1.21.2 以上的 Java 版客戶端；基岩版與經 ViaBackwards 連入的舊版客戶端時間不準，預設略過。
  * 142 份正式服錄製 0 誤判；模擬 1.33 倍以上的加速 11 秒內全部抓到，1.1 倍速持續約 15 秒以上即可抓到。
* **Transaction 同步（PING / PONG）**：
  * 每秒對每位玩家送一次 PING，測量真實延遲（顯示在玩家頁），並確認客戶端何時收到伺服器的權限變更，避免切換飛行 / 創造模式時誤判。
* **信用點數與分級處罰**：
  * 每位玩家一個信用點數（預設 500 / 1000），玩家可用 `/zs trust` 查看自己的分數。
  * 違規時警告並扣分，累積到門檻就踢出（附原因與錯誤碼），踢出後 30 分鐘內再犯會直接踢出。
  * 信用越高，需要越多次違規才會被踢；連續在線沒有違規會慢慢加分（每日有上限）。
  * 分數過低時無法進服（不是封鎖），提示玩家開客服單；管理員可隨時調整分數，所有修改都有紀錄。
  * 管理員把事件判定為合法（誤判）時，自動退還該事件扣掉的分數；可一次判定某位玩家的所有事件。
  * 伺服器 TPS 過低時暫停處罰，只記錄並通知管理員。
* **伺服器停頓偵測**：
  * 獨立的看門狗執行緒偵測整個伺服器的停頓（例如 GC），停頓後的寬限時間內不累積違規，並在後台記錄停頓長度。
* **PING 未回應檢查（實驗中，只通知管理員）**：
  * 客戶端還在正常送出遊戲封包，卻超過 30 秒沒有回應伺服器的 PING（故意不回就能躲過 Timer 檢查），判定為異常並通知管理員。
  * 原版客戶端每個 tick 都會處理 PING；正式服 142 份錄製中最久只等了 7 秒。客戶端卡頓剛恢復的情況另有保險（要連續 100 個 tick 都沒回應才判定）。
* **攻擊距離（Reach）檢查（實驗中，只通知管理員）**：
  * 追蹤每位玩家客戶端看得到的實體位置（含 26.3 的分段位移，跳躍弧線的每個點都記），攻擊時計算「攻擊者眼睛到目標碰撞箱的最短距離」，超過 3.1 格就通知管理員並自動錄製。
  * 延遲與移動插值都算進去：以最後一次確認收到的 PING 為準，目標在那之後可能出現的每個位置（含兩點之間）都取最近的，所以網路延遲不會造成誤判；戰鬥中（10 秒內攻擊過）PING 改為每 0.1 秒一次，能確定的攻擊更多。無法確定時（實體出生在記錄之前、目標坐在坐騎上、自己騎乘、創造模式、互動距離被修改、剛被傳送、客戶端剛卡頓）一律不判定。
  * 基岩版另用寬鬆上限 4.5 格，並再多放寬 1 秒的目標位置。
* **攻擊視線（Hitboxes）檢查（實驗中，只通知管理員）**：
  * 攻擊的那個 tick 結束時，檢查視線是否打中目標：視角取攻擊當下到這個 tick 送出的視角之間（含插值）、眼睛取最近兩個位置與站立 / 潛行 / 游泳三種高度，只要有一條打中任一個可能的碰撞箱（放寬 0.1 格）就算合法。專打不看目標的殺戮光環。
* **封包順序檢查（實驗中，只通知管理員）**：
  * 原版客戶端每個 tick 內的攻擊、揮手、互動、挖掘、使用物品、按鍵、疾跑 / 潛行一定在移動封包之前送出；外掛常在移動之後才插入攻擊。正式服 342 份錄製、25,718 個操作封包 0 次觸發；把攻擊延到移動之後，534 次中 530 次觸發。
* **實測（測試服，測試客戶端）**：30 人（26 Java＋4 基岩版）在平台上走動並互相攻擊 5 分鐘、約 3,300 次攻擊（含網路延遲、卡頓情境）：以上三項 0 誤判；遠距離、不看目標、移動後才攻擊、基岩版 6 格外攻擊都會通知。ZeroSentinel 合計約佔 1 個 CPU 核心的 3.6%（全部在網路執行緒），TPS 20。
* **世界副本（移動模擬開發中）**：
  * 每位玩家一份「客戶端看到的方塊世界」（區塊載入 / 卸載、方塊變更、玩家放 / 挖方塊的預測與伺服器確認），是之後移動模擬的基礎；目前只建立副本，不做判定。
  * 方塊碰撞箱表在開服時直接從伺服器讀取，伺服器升級版本不需要更新插件的資料。
  * 錄製檔開頭會存入玩家周圍的方塊（預設半徑 2 個區塊），錄製檔可以離線重跑。
  * 管理員可用 `/zs debug world <玩家> [半徑]`（需開啟 `debug.enabled`）比對副本與伺服器世界。實測 30 人同時在線全部一致；每位玩家約 5 MB（視距 7）。
* **移動模擬（開發中，只記錄偏差）**：
  * 照 26.x 原版程式碼移植，每個 tick 預測位置並與客戶端回報比對：
    * 地面 / 空中：按鍵、潛行減速與邊緣不掉落、疾跑、跳躍、摩擦與 26.x 的摩擦 / 空氣阻力屬性、重力、方塊速度與跳躍倍率、碰撞與台階。
    * 水與岩漿：流動推力、游泳、水中跳躍與下沉、跳出水面、深海漫遊、海豚的恩典、游泳 / 爬行姿勢。
    * 環境方塊：梯子、藤蔓、鷹架、蜘蛛網、甜莓叢、細雪（含皮革靴）、蜂蜜塊、泡泡柱、黏液塊與床的反彈。
    * 外力：擊退、爆炸與風彈、鞘翅滑翔、煙火推進。
    * 坐騎（玩家控制的）：船與竹筏、馬類（馬、驢、騾、骷髏馬、殭屍馬，含蓄力跳躍與後腳站立）、豬（胡蘿蔔釣竿與加速）、快樂惡魂（挽具）、駱駝（衝刺與疾跑加速）、熾足獸（扭曲蕈釣竿、站在岩漿上、受凍減速）。
  * 伺服器送來的屬性、效果、擊退、游泳 / 鞘翅 / 姿勢、傳送、煙火，都等客戶端確實收到（PING 確認）才套用，不用跳過不判定；確認還在路上時兩種情況都試（transaction 夾擊）。
  * 模擬 26.1 以上與 1.21.5～1.21.11（經 ViaBackwards，依各版本的物理）的 Java 客戶端；創造飛行、激流三叉戟衝刺時暫不模擬；碰撞箱重疊、會推人的實體會把推擠算進去（只有水平方向、每軸在推擠上限內，而且重算後完全吻合才接受；上限依實體寬度照原版公式計算，例如羊約 0.054 格/tick；幻翼、史萊姆等尺寸會變的生物也算），算不出來才不判定；礦車、鸚鵡螺不模擬；馬在水中或梯子上、駱駝坐下或站起來的動畫中不模擬。
  * **移動檢查（experimental，只通知）**：偏差 ≥ 0.001 格的 tick 累積到會衰減的緩衝，超過上限就建立事件（分類 Movement）、自動錄製並通知管理員。不扣信用、不警告、不踢出。可選擇開啟**回拉**（1.22.0，預設關閉）：緩衝超過 0.5 時把玩家傳送回最後一個吻合的位置。`/zs debug move <玩家>` 可查看偏差分布。
  * 實測：原版客戶端在各種環境約 1 萬 tick 0 次通知；測試客戶端飛行約 1 秒內、水平加速 10% 約 9 秒內通知。
  * 原版 26.3 客戶端在測試服實測（各種障礙物、水與岩漿、被擊退、風彈、鞘翅與煙火），數萬個 tick 偏差全部 < 0.000001 格（逐位相同）。
* **效能統計 `/zs perf`**：
  * 列出錄製、客戶端回報、封包檢查、送出 PING 各段每秒處理幾次、平均與最高耗時、約佔多少 CPU；抽樣量測，成本極低。
  * 實測 32 人在線（26 Java＋4 基岩版＋2 作弊測試客戶端）：合計約佔 1 個 CPU 核心的 1.4%，全部在網路執行緒，TPS 維持 20、MSPT 約 9～11。
* **版本統計**：
  * `/zs versions` 列出線上玩家使用的各個 Java 版本與人數，以及基岩版人數。
* **封包錄製（黑盒子）**：
  * 每位玩家一個固定大小的環形緩衝區（預設 256 KB），隨時保存最近 10 秒的封包，寫入時不配置任何物件。
  * 記錄玩家送給伺服器的所有封包，以及伺服器送給玩家、與判定有關的封包（位置同步、玩家自己的擊退、爆炸、方塊變更、實體、效果、屬性、PING 等）；區塊資料與其他實體的速度不記錄。
  * 管理員可手動錄製，也會在產生新事件時自動錄製（包含事件前 10 秒與事件後 5 秒）。
  * 錄製檔為 `.zsr.gz`，單檔有容量上限；錄製中寫入 `.part`，當機後下次啟動自動修復。
  * 總容量上限與保留天數自動清理，每次錄製結束都會檢查上限。
* **離線回放工具**：
  * 不需要開伺服器，直接用插件 jar 查看與檢查錄製檔：`info`、`dump`、`test`（回歸測試題庫 `legit/`、`cheat/`）。
* **事件與錯誤碼**：
  * 同一位玩家、同一個分類在 60 秒內的連續違規算同一個事件。
  * 每次發訊息給玩家都附上一組新的錯誤碼（例如 `7KQ2-M9XT4`），完全隨機、與檢查項目無關，玩家無法從中得知任何判定資訊；同一事件可以有很多組錯誤碼。
  * 錯誤碼排除容易看錯的字元，並帶有檢查碼，玩家抄錯時會直接判定為無效。
  * 管理員可用錯誤碼查詢事件，並判定為「合法」或「作弊」，累積誤判統計。
* **箱子 UI 管理介面**：
  * 玩家列表 → 玩家頁（客戶端協議、是否為基岩版、開始 / 停止錄製、最近事件）→ 事件頁（所有錯誤碼、錄製檔、判定按鈕）。
  * 只接受左鍵，Shift、右鍵、拖曳一律無效；介面帶有 `ZeroSentinelHolder` 簽署，方便其他插件辨識。
* **資料庫（SQLite / MySQL / MariaDB）**：
  * 預設 SQLite；多台伺服器要共用信用點數與事件時可改用 MySQL 或 MariaDB（`storage.database.type: mysql`），資料表可加前綴。
  * 單一寫入執行緒，批次交易寫入；同一事件的大量違規只佔一筆待寫入（髒資料標記）。
  * 單一讀取執行緒（SQLite 使用 WAL 模式讀寫互不阻擋）；讀取優先使用記憶體快取（LRU）。
  * MySQL 連線中斷（逾時或資料庫重啟）時自動重新連線，未寫入的資料保留到下次寫入。
  * 過期資料分批清理，不會長時間鎖住資料庫。
* **基岩版辨識**：
  * 安裝 Floodgate 時透過 Floodgate API 辨識基岩版玩家（不使用名稱前綴判斷）。
* **設定檔自動補齊**：
  * `config.yml` 與 `messages.yml` 缺少的項目會在啟動與重載時自動補上，保留原本的值。
  * 所有顯示文字都在 `messages.yml`，支援 `&` 色碼。
* **檢查更新**：
  * 啟動時以非同步方式向 GitHub Releases 檢查更新，結果快取 10 分鐘，不會定時輪詢。
  * 具備 `zerosentinel.version` 權限的管理員登入 3 秒後會收到新版本提醒，兩項功能都可在 `config.yml` 的 `update-checker` 關閉。

## 需求

* Paper 26.3 以上（Purpur 等相容的 Paper 分支也可使用；不支援 Folia）
* Java 25
* [PacketEvents](https://modrinth.com/plugin/packetevents) 2.14.0 以上（必要）
* Floodgate（選用，辨識基岩版玩家）
* SQLite 與 MySQL 驅動會由伺服器在第一次啟動時自動下載
* 使用 MySQL 時：MySQL 5.7 以上或 MariaDB 10.3 以上

## 指令與權限

本插件主指令為 `/zerosentinel`。

| 指令 | 說明 | 執行端 | 權限節點 | 預設 |
| :--- | :--- | :--- | :--- | :--- |
| `/zs` | 開啟箱子 UI 管理介面 | 僅限玩家 | `zerosentinel.gui` | OP |
| `/zs help` | 顯示指令說明 | 遊戲內 / 控制台 | `zerosentinel.help` | OP |
| `/zs record <玩家\|all> [秒數]` | 存下最近的封包並繼續錄製（`all` = 所有線上玩家） | 遊戲內 / 控制台 | `zerosentinel.record` | OP |
| `/zs record stop <玩家\|all>` | 提前停止錄製並存檔 | 遊戲內 / 控制台 | `zerosentinel.record` | OP |
| `/zs lookup <錯誤碼>` | 查詢錯誤碼對應的事件 | 遊戲內 / 控制台 | `zerosentinel.lookup` | OP |
| `/zs verdict <事件ID或錯誤碼> <legit\|cheat> [備註]` | 判定事件為合法或作弊（合法時自動退還扣分） | 遊戲內 / 控制台 | `zerosentinel.verdict` | OP |
| `/zs verdict player <玩家> <legit\|cheat> [備註]` | 一次判定該玩家所有未判定的事件（可離線） | 遊戲內 / 控制台 | `zerosentinel.verdict` | OP |
| `/zs versions` | 統計線上玩家使用的版本 | 遊戲內 / 控制台 | `zerosentinel.versions` | OP |
| `/zs perf [reset]` | 查看各段封包處理耗時（`reset` 歸零重新統計） | 遊戲內 / 控制台 | `zerosentinel.perf` | OP |
| `/zs trust` | 查看自己的信用點數 | 僅限玩家 | `zerosentinel.trust` | 所有人 |
| `/zs trust <玩家>` | 查看玩家的信用點數（可離線） | 遊戲內 / 控制台 | `zerosentinel.trust.admin` | OP |
| `/zs trust <玩家> <set\|add\|take> <數值> [原因]` | 修改玩家的信用點數（可離線，會留下紀錄） | 遊戲內 / 控制台 | `zerosentinel.trust.admin` | OP |
| `/zs debug flag <玩家>` | 建立測試事件並發警告給玩家（需開啟 `debug.enabled`） | 遊戲內 / 控制台 | `zerosentinel.debug` | OP |
| `/zs debug violation <玩家>` | 模擬一次「客戶端回報異常」違規，走完整處罰流程（需開啟 `debug.enabled`） | 遊戲內 / 控制台 | `zerosentinel.debug` | OP |
| — | 接收違規、踢出、拒絕進服的通知 | — | `zerosentinel.alerts` | OP |
| `/zs reload` | 重新載入 `config.yml` 與 `messages.yml` | 遊戲內 / 控制台 | `zerosentinel.reload` | OP |
| `/zs version` | 檢查更新 | 遊戲內 / 控制台 | `zerosentinel.version` | OP |

> 指令別名：`/zs` 等同 `/zerosentinel`。
>
> `zerosentinel.admin` 與 `zerosentinel.*` 包含以上所有權限。`zerosentinel.trust`（查看自己的分數）預設所有玩家都有。

## 使用範例

### 1. 玩家回報被誤判
1. 玩家提供錯誤碼，例如 `7KQ2-M9XT4`：
   ```bash
   /zs lookup 7KQ2-M9XT4
   ```
2. 確認是誤判後標記為合法：
   ```bash
   /zs verdict 7KQ2-M9XT4 legit 蜂蜜塊邊緣跳躍
   ```

### 2. 錄製可疑玩家
```bash
/zs record Steve 120
```
錄製檔會存在 `plugins/ZeroSentinel/recordings/<日期>/`。

### 3. 用離線工具查看錄製檔
```bash
java -jar ZeroSentinel-1.1.1.jar info recordings/2026-11-16/123045_Steve_manual.zsr.gz
java -jar ZeroSentinel-1.1.1.jar dump recordings/2026-11-16/123045_Steve_manual.zsr.gz 50
java -jar ZeroSentinel-1.1.1.jar test 題庫資料夾
```

## 設定檔

| 欄位 | 說明 | 預設 |
| :--- | :--- | :--- |
| `record.enabled` | 是否錄製 | `true` |
| `record.buffer-kb` | 每位玩家的緩衝區大小（KB） | `256` |
| `record.buffer-seconds` | 開始錄製時往前保留幾秒 | `10` |
| `record.max-packet-kb` | 單一封包超過此大小只記錄 ID 與長度 | `32` |
| `record.on-flag` / `after-flag-seconds` | 新事件自動錄製 / 事件後繼續錄幾秒 | `true` / `5` |
| `record.manual-max-seconds` | 手動錄製最長秒數 | `300` |
| `record.max-session-mb` | 單一錄製檔最大未壓縮容量 | `32` |
| `storage.recordings.max-total-mb` / `retention-days` | 錄製檔總容量上限 / 保留天數 | `2048` / `30` |
| `storage.database.type` | 資料庫類型 `sqlite` / `mysql`（需重啟） | `sqlite` |
| `storage.database.mysql.*` | host、port、database、username、password、parameters、table-prefix | `127.0.0.1` / `3306` / `minecraft` / `root` / 空 / … / `zs_` |
| `storage.database.flush-seconds` / `batch-size` | 資料庫批次寫入間隔 / 累積筆數 | `5` / `500` |
| `storage.database.cache-size` / `retention-days` | 記憶體快取事件數 / 保留天數 | `2000` / `30` |
| `events.merge-window-seconds` | 合併為同一事件的時間 | `60` |
| `gui.record-seconds` | 介面「開始錄製」的秒數 | `60` |
| `display.time-format` | 時間顯示格式 | `yyyy-MM-dd HH:mm:ss` |
| `checks.join-grace-seconds` | 進服、切換世界、重生後不檢查的秒數 | `15` |
| `checks.client-report.silence-seconds` / `interval-seconds` | 幾秒沒回報算違規 / 持續時每隔幾秒再算 | `10` / `10` |
| `checks.client-report.kick-after` | 正常信用下累積幾次踢出 | `6` |
| `checks.client-report.repeat-kick-minutes` | 踢出後幾分鐘內再犯直接踢 | `30` |
| `checks.client-report.trust-per-violation` / `trust-per-kick` | 每次違規 / 踢出扣的信用 | `5` / `30` |
| `checks.client-frozen.enabled` / `kick-after-seconds` | 客戶端卡住時踢出（不扣信用） / 幾秒後踢出 | `true` / `60` |
| `checks.timer.enabled` / `check-bedrock` / `check-legacy-clients` | Timer 檢查 / 檢查基岩版 / 檢查 1.21.2 以前的客戶端 | `true` / `false` / `false` |
| `checks.timer.max-ahead-ms` / `alert-interval-seconds` | 客戶端最多可超前的時間 / 同一玩家通知間隔 | `1000` / `10` |
| `checks.transaction-timeout.enabled` / `timeout-seconds` / `alert-interval-seconds` | PING 未回應檢查 / 判定秒數 / 通知間隔 | `true` / `30` / `30` |
| `checks.reach.enabled` / `max-distance` / `hitbox-expand` / `alert-interval-seconds` | 攻擊距離檢查 / 距離上限（格）/ 碰撞箱放寬 / 通知間隔 | `true` / `3.1` / `0.0` / `10` |
| `checks.reach.combat-transaction-interval-ms` | 戰鬥中的 PING 間隔（毫秒） | `100` |
| `checks.reach.bedrock.enabled` / `max-distance` / `extra-latency-ms` | 基岩版攻擊距離 / 上限 / 額外放寬 | `true` / `4.5` / `1000` |
| `checks.hitboxes.enabled` / `expand` / `debug` | 攻擊視線檢查 / 碰撞箱放寬 / 印出判定資料 | `true` / `0.1` / `false` |
| `checks.packet-order.enabled` / `check-legacy-clients` | 封包順序檢查 / 檢查舊版客戶端 | `true` / `false` |
| `movement.world.enabled` / `max-chunks` / `snapshot-radius` | 世界副本 / 每人最多區塊柱 / 錄製快照半徑 | `true` / `1089` / `2` |
| `movement.simulation.enabled` / `debug` | 移動模擬 / 後台印出偏差並自動錄製 | `true` / `false` |
| `movement.check.enabled` / `min-offset` / `decay` / `buffer-limit` / `alert-interval-seconds` | 移動檢查（只通知）：忽略的偏差、緩衝衰減、通知門檻、通知間隔 | `true` / `0.001` / `0.98` / `1.0` / `10` |
| `movement.check.setback.enabled` / `buffer` / `cooldown-ms` / `max-age-seconds` / `max-distance` | 回拉：開關、回拉門檻、冷卻、吻合位置最舊幾秒、最遠幾格 | `false` / `0.5` / `500` / `10` / `16.0` |
| `perf.enabled` | `/zs perf` 耗時統計 | `true` |
| `checks.packets.enabled` / `check-bedrock` / `cancel` | 封包層檢查 / 檢查基岩版 / 取消防崩服封包 | `true` / `false` / `true` |
| `checks.packets.actions.<規則>` | 每條規則的處理：`alert` / `warn` / `kick` | 防崩服 `kick`、異常 `warn`、重複疾跑 `alert` |
| `checks.packets.crash.*` | 踢出次數 / 次數歸零秒數 / 再犯分鐘 / 每次扣分 / 踢出扣分 | `3` / `30` / `30` / `10` / `30` |
| `checks.packets.bad.trust-per-violation` | 異常封包每次扣分 | `5` |
| `checks.packets.alert-interval-seconds` / `disabled` | 同一規則通知間隔 / 關閉的規則 | `10` / `[]` |
| `checks.packets.limits.*` | 名稱、補全、插件訊息、書本、告示牌上限 | `50` / `2048` / `32767` / `100`·`1024`·`32` / `384` |
| `transaction.interval-ms` | 每位玩家送 PING 的間隔（毫秒） | `1000` |
| `trust.start` / `max` | 初始分數 / 上限 | `500` / `1000` |
| `trust.deny-join-at` | 分數小於等於此值無法進服（-1 關閉） | `0` |
| `trust.gain.amount` / `every-minutes` / `daily-cap` | 在線無違規加分 | `2` / `30` / `20` |
| `trust.high.*` / `trust.low.*` | 高 / 低信用的門檻與倍率 | `800 ×2` / `300 ×0.5` |
| `lag.stall-threshold-ms` / `grace-seconds` | 停頓判定 / 停頓後寬限 | `1000` / `5` |
| `lag.min-tps` | TPS 低於此值暫停處罰 | `18.0` |
| `debug.enabled` | 開啟 `/zs debug` 測試指令 | `false` |
| `update-checker.check-on-startup` / `notify-on-join` | 啟動檢查更新 / 管理員登入提醒 | `true` / `true` |


# ZeroSentinel


> **Update Checker**: When [HttpHub](https://github.com/clre20/HttpHub) is installed, update checks and operator login alerts are handled centrally by HttpHub via virtual threads, preventing redundant background connections.

ZeroSentinel is an anti-cheat plugin for Paper (Minecraft 26.3+) servers, built for the lowest possible false-positive rate and the highest accuracy. It currently provides packet recording and replay, an event and error-code system, trust scores, tiered punishments, and the first check, "abnormal client reporting"; more checks will follow.

## Features

* **Abnormal client reporting / unresponsive client**:
  * A normal Java client (1.9–26.x) sends movement or tick-end packets every second, even while AFK.
  * More than 10 seconds without them **while still chatting, running commands, clicking or attacking** is flagged as abnormal (bots, position-freezing hacks) and goes through the full punishment flow.
  * More than 60 seconds without them **and no actions at all** is treated as a frozen client: no trust loss, no warnings, the player is asked to rejoin.
  * Skipped for 15 seconds after join, world change and respawn, while dead, and for 5 seconds after a whole-server stall; Bedrock is skipped by default.
  * Replayed against 160+ real recordings with zero false positives.
* **Crash-exploit & bad-packet checks**:
  * Crash exploits: NaN or out-of-world positions, out-of-range hotbar slots, and oversized anvil names, tab completions, plugin messages, books and signs. By default the packet is blocked, the player is warned and loses trust, and 3 hits within 30 seconds kick.
  * Bad packets: out-of-range pitch, confirming a teleport that was never sent, flying without permission, creative inventory actions outside creative, attacking or interacting with yourself. By default they warn and deduct trust but never kick by count.
  * Repeated sprint state, and a rotation packet whose angles did not change (1.18.0, not checked while riding): alert staff only.
  * Each rule's action (alert / warn / kick) is configurable under `checks.packets.actions`, or a rule can be turned off in `checks.packets.disabled`.
  * Bedrock players are always alert-only (their packets come from Geyser) while crash packets are still blocked; bad-packet rules skip Bedrock by default.
  * Two weeks of production observation: zero hits from legitimate players (the only rule that caught legitimate mods was removed in 1.3.0).
  * Paper itself also rejects NaN positions and oversized books and signs, and ViaVersion drops creative-inventory packets from older clients outside creative mode; ZeroSentinel covers the rest and keeps an event record.
* **Timer check (experimental, alerts only)**:
  * Every client tick end is counted as 50 ms; the client's clock can never run ahead of real time, so running more than 1 second ahead is flagged as timer/speed.
  * PING replies are used as the client clock, so packet bursts after network or server stalls, and catch-up ticks after a client freeze, are not mistaken for speed; skipped during stall, join, world-change and respawn grace periods.
  * Only Java clients 1.21.2+ are checked; Bedrock and older clients joining through ViaBackwards have unreliable tick timing and are skipped by default.
  * Zero false positives on 142 production recordings; simulated timers of 1.33× and above are all caught within 11 seconds, and 1.1× is caught after about 15 seconds.
* **Transaction sync (PING / PONG)**:
  * Sends each player a PING every second to measure real latency (shown on the player page) and to know when the client has received ability changes, avoiding false flags when flight or creative mode is toggled.
* **Trust score & tiered punishments**:
  * Every player has a trust score (500 / 1000 by default); players can check theirs with `/zs trust`.
  * Violations warn and deduct points; reaching the threshold kicks with a reason and error code, and re-offending within 30 minutes of a kick kicks immediately.
  * Higher trust needs more violations before a kick; clean playtime slowly restores points (with a daily cap).
  * Players at or below the minimum cannot join (not a ban) and are told to open a support ticket; staff can adjust scores anytime and every change is logged.
  * Marking an event legit (false positive) automatically refunds the points it deducted; all of a player's events can be judged at once.
  * Punishments pause when TPS is low; violations are only logged and reported to staff.
* **Server stall detection**:
  * A dedicated watchdog thread detects whole-server stalls (e.g. GC) and ignores violations during the grace period afterwards.
* **Unanswered PING check (experimental, alerts only)**:
  * A client that keeps sending gameplay packets but has not answered the server's PING for over 30 seconds (withholding replies would blind the timer check) is reported to staff.
  * Vanilla clients answer PINGs every tick; the longest wait across 142 production recordings was 7 seconds. A client just recovering from a freeze is covered too (100 consecutive ticks without a reply are required).
* **Reach check (experimental, alerts only)**:
  * Tracks the entities each client can see (including 26.3 stepped deltas, so every point of a jump arc is kept) and, on every attack, measures the shortest distance from the attacker's eyes to the target's hitbox; anything beyond 3.1 blocks alerts staff and starts a recording.
  * Latency and interpolation are accounted for: every position the target may have had on the client since the last acknowledged PING (including points in between) is considered. During combat (an attack within 10 s) PINGs are sent every 0.1 s so more attacks can be judged. Anything uncertain (entity spawned before tracking, target riding, attacker riding, creative mode, modified interaction range, just teleported, client just stalled) is skipped.
  * Bedrock players use a looser 4.5-block limit plus one extra second of target positions.
* **Hitboxes check (experimental, alerts only)**:
  * At the end of the attacking tick, checks that the line of sight hit the target: rotations between the moment of the attack and the rotation sent that tick (interpolated), the last two eye positions and standing / sneaking / swimming eye heights; any ray hitting any possible hitbox (expanded by 0.1) is legitimate. Catches kill auras that do not aim.
* **Packet order check (experimental, alerts only)**:
  * Vanilla clients always send attacks, swings, interactions, digging, item use, input and sprint/sneak before the movement packet of a tick; cheats often inject attacks after it. 342 production recordings with 25,718 such packets never triggered it; attacks moved after the movement packet were caught 530 of 534 times.
* **Testing (test server, scripted clients)**: 30 players (26 Java + 4 Bedrock) moving and fighting for 5 minutes, ~3,300 attacks including lag and freeze scenarios: 0 false flags across the three checks; long reach, not aiming, attacking after movement and Bedrock hits from 6 blocks were all reported. ZeroSentinel used ~3.6% of one CPU core in total (all on network threads); TPS 20.
* **World replica (movement simulation in development)**:
  * Each player gets a copy of the block world as their client sees it (chunk loads / unloads, block changes, and predicted block placements / breaks until the server acknowledges them). It is the foundation for movement simulation; no checks use it yet.
  * The collision shape table is read from the server at startup, so server updates do not require new plugin data.
  * Recordings now start with a snapshot of the blocks around the player (radius 2 chunks by default) so they can be replayed offline.
  * Staff can compare a player's replica with the server world using `/zs debug world <player> [radius]` (requires `debug.enabled`). With 30 players online every compared block matched; about 5 MB per player at view distance 7.
* **Movement simulation (in development, logging only)**:
  * Ported from the 26.x game code; every tick is predicted and compared with the client's reported position:
    * Ground / air: input, sneak slowdown and edge protection, sprinting, jumping, friction and the 26.x friction / air drag attributes, gravity, block speed and jump factors, collisions and step-up.
    * Water and lava: currents, swimming, jumping and sinking in liquids, jumping out of water, Depth Strider, Dolphin's Grace, swimming / crawling pose.
    * Special blocks: ladders, vines, scaffolding, cobwebs, sweet berry bushes, powder snow (including leather boots), honey blocks, bubble columns, slime block and bed bounces.
    * External forces: knockback, explosions and wind charges, elytra gliding, firework boosting.
    * Player-controlled mounts: boats and rafts, horses (horse, donkey, mule, skeleton / zombie horse, including charged jumps and rearing), pigs (carrot on a stick and boosting), happy ghasts (harness), camels (dash and sprint bonus), striders (warped fungus on a stick, walking on lava, cold slowdown).
  * Attributes, effects, knockback, swimming / elytra / pose, teleports and fireworks sent by the server are applied when the client has actually received them (confirmed with a PING); while the confirmation is still on its way both cases are tried (transaction sandwich).
  * 26.1+ Java clients and 1.21.5–1.21.11 clients (through ViaBackwards, simulated with each version's physics); creative flight and riptide dashes are skipped for now; pushing by overlapping entities that can push is accounted for (horizontal only, within the per-axis push limit computed from each entity's width with the vanilla formula, e.g. about 0.054 blocks/tick for a sheep; variable-size mobs such as phantoms and slimes count too, and only if the re-simulated tick matches exactly), otherwise the tick is skipped; minecarts and nautiluses are not simulated; horses in water or on ladders and camels sitting down or standing up are skipped.
  * **Movement check (experimental, alerts only)**: ticks with an offset of at least 0.001 blocks add to a decaying buffer; when it passes the limit an event (category Movement) is created, recorded and sent to admins. No trust loss, warnings or kicks. An optional **setback** (1.22.0, off by default) teleports the player back to the last matching position once the buffer passes 0.5. `/zs debug move <player>` shows the offset distribution.
  * Tested: the vanilla client produced 0 alerts over ~10,000 ticks in every environment; a test client flying was alerted within ~1 second and a 10% horizontal speed boost within ~9 seconds.
  * With the vanilla 26.3 client on the test server (every obstacle type, water and lava, knockback, wind charges, elytra and fireworks), tens of thousands of ticks matched with offsets below 0.000001 blocks (bit-for-bit identical).
* **Performance stats `/zs perf`**:
  * Shows calls per second, average and peak time, and approximate CPU share for recording, client reporting, packet checks and PING sending; sampled, with negligible overhead.
  * Measured with 32 players online (26 Java + 4 Bedrock + 2 cheat test clients): about 1.4% of one CPU core in total, all on network threads; TPS stayed at 20 with ~9–11 ms MSPT.
* **Version statistics**:
  * `/zs versions` lists online players by Java version plus the Bedrock count.
* **Packet recording (black box)**:
  * A fixed-size ring buffer per player (256 KB by default) keeps the last 10 seconds of packets with zero allocation on write.
  * Records every packet the player sends and the server-sent packets relevant to detection (position sync, the player's own knockback, explosions, block changes, entities, effects, attributes, PING, …); chunk data and other entities' velocity are excluded.
  * Recordings can be started manually and start automatically on new events (10 seconds before, 5 seconds after).
  * Files are `.zsr.gz` with a per-file size cap; in-progress files are written as `.part` and repaired on the next start after a crash.
  * Total size cap and retention are enforced automatically, checked after every recording.
* **Offline replay tool**:
  * Inspect and verify recordings with the plugin jar, no server needed: `info`, `dump`, `test` (regression suites `legit/` and `cheat/`).
* **Events & error codes**:
  * Consecutive violations by the same player in the same category within 60 seconds form one event.
  * Every message sent to a player carries a fresh error code (e.g. `7KQ2-M9XT4`) that is fully random and unrelated to the check, so players learn nothing about detection; one event can have many codes.
  * Codes avoid easily confused characters and include a check digit, so mistyped codes are rejected.
  * Staff look up events by code and mark them legit or cheat, building false-positive statistics.
* **Chest GUI**:
  * Player list → player page (client protocol, Bedrock flag, start/stop recording, recent events) → event page (all error codes, recording file, verdict buttons).
  * Left-click only; Shift, right-click, and drag do nothing. Inventories carry a `ZeroSentinelHolder` signature for other plugins to identify.
* **Database (SQLite / MySQL / MariaDB)**:
  * SQLite by default; switch to MySQL or MariaDB (`storage.database.type: mysql`) to share trust scores and events across servers, with an optional table prefix.
  * One writer thread with batched transactions; repeated violations of one event take a single pending write (dirty flag).
  * One reader thread (SQLite uses WAL so reads and writes do not block each other); reads hit an in-memory LRU cache first.
  * MySQL connections are re-established automatically after timeouts or database restarts; unwritten data is kept for the next write.
  * Expired data is deleted in small batches to avoid long locks.
* **Bedrock detection**:
  * Uses the Floodgate API when installed (never relies on name prefixes).
* **Auto-completing config files**:
  * Missing keys in `config.yml` and `messages.yml` are added on startup and reload while keeping existing values.
  * All displayed text lives in `messages.yml` with `&` color code support.
* **Update checker**:
  * Checks GitHub Releases asynchronously on startup; results are cached for 10 minutes with no polling.
  * Admins with `zerosentinel.version` are notified 3 seconds after joining; both features can be disabled under `update-checker`.

## Requirements

* Paper 26.3+ (compatible Paper forks such as Purpur also work; Folia is not supported)
* Java 25
* [PacketEvents](https://modrinth.com/plugin/packetevents) 2.14.0+ (required)
* Floodgate (optional, for Bedrock detection)
* The SQLite and MySQL drivers are downloaded automatically by the server on first start
* For MySQL: MySQL 5.7+ or MariaDB 10.3+

## Commands & Permissions

The primary command for this plugin is `/zerosentinel`.

| Command | Description | Executor | Permission Node | Default |
| :--- | :--- | :--- | :--- | :--- |
| `/zs` | Open the chest GUI | Player only | `zerosentinel.gui` | OP |
| `/zs help` | Show command help | In-game / Console | `zerosentinel.help` | OP |
| `/zs record <player\|all> [seconds]` | Save recent packets and keep recording (`all` = every online player) | In-game / Console | `zerosentinel.record` | OP |
| `/zs record stop <player\|all>` | Stop recording early and save | In-game / Console | `zerosentinel.record` | OP |
| `/zs lookup <code>` | Look up the event behind an error code | In-game / Console | `zerosentinel.lookup` | OP |
| `/zs verdict <eventId\|code> <legit\|cheat> [note]` | Mark an event legit or cheat (legit refunds deducted points) | In-game / Console | `zerosentinel.verdict` | OP |
| `/zs verdict player <player> <legit\|cheat> [note]` | Judge all of a player's unjudged events at once (offline OK) | In-game / Console | `zerosentinel.verdict` | OP |
| `/zs versions` | Count online players by version | In-game / Console | `zerosentinel.versions` | OP |
| `/zs perf [reset]` | Show packet-processing cost per stage (`reset` starts over) | In-game / Console | `zerosentinel.perf` | OP |
| `/zs trust` | Show your own trust score | Player only | `zerosentinel.trust` | Everyone |
| `/zs trust <player>` | Show a player's trust score (offline OK) | In-game / Console | `zerosentinel.trust.admin` | OP |
| `/zs trust <player> <set\|add\|take> <value> [reason]` | Change a player's trust score (offline OK, logged) | In-game / Console | `zerosentinel.trust.admin` | OP |
| `/zs debug flag <player>` | Create a test event and warn the player (requires `debug.enabled`) | In-game / Console | `zerosentinel.debug` | OP |
| `/zs debug violation <player>` | Simulate one abnormal-reporting violation through the full punishment flow (requires `debug.enabled`) | In-game / Console | `zerosentinel.debug` | OP |
| — | Receive violation, kick and join-denial alerts | — | `zerosentinel.alerts` | OP |
| `/zs reload` | Reload `config.yml` and `messages.yml` | In-game / Console | `zerosentinel.reload` | OP |
| `/zs version` | Check for updates | In-game / Console | `zerosentinel.version` | OP |

> Alias: `/zs` is the same as `/zerosentinel`.
>
> `zerosentinel.admin` and `zerosentinel.*` include every permission above.