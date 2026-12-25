package clre20.zeroSentinel.check.order;

import clre20.zeroSentinel.check.reach.CombatState;
import clre20.zeroSentinel.record.RecordEntry;
import clre20.zeroSentinel.record.RecordingReader;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.PacketSide;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** 封包順序（Post）：所有正常錄製 0 次觸發；把攻擊移到移動封包之後就會觸發 */
class PostOrderReplayTest {

    private static final Set<PacketTypeCommon> ACTIONS = Set.of(
            PacketType.Play.Client.ATTACK, PacketType.Play.Client.INTERACT_ENTITY, PacketType.Play.Client.ANIMATION,
            PacketType.Play.Client.PUNCH, PacketType.Play.Client.PLAYER_DIGGING, PacketType.Play.Client.USE_ITEM,
            PacketType.Play.Client.PLAYER_INPUT, PacketType.Play.Client.ENTITY_ACTION);

    @Test
    void legitNeverPost() throws Exception {
        String root = System.getProperty("zs.corpus");
        Assumptions.assumeTrue(root != null && Files.isDirectory(Path.of(root, "legit")), "未指定題庫，略過");
        int files = 0, actions = 0, flagged = 0, attacks = 0, moved = 0;
        for (String dir : new String[]{"legit", "timer", "frozen"}) {
            Path d = Path.of(root, dir);
            if (!Files.isDirectory(d)) {
                continue;
            }
            try (Stream<Path> s = Files.list(d)) {
                for (Path f : s.filter(p -> p.toString().endsWith(".zsr.gz")).sorted().toList()) {
                    try (RecordingReader r = new RecordingReader(f)) {
                        var h = r.header();
                        if (h.bedrock() || h.clientProtocol() < 768 || h.serverProtocol() != 777) {
                            continue;
                        }
                        files++;
                        CombatState cs = new CombatState();
                        CombatState shifted = new CombatState();
                        boolean pendingAttack = false;
                        RecordEntry e;
                        while ((e = r.next()) != null) {
                            if (e.direction() != RecordEntry.CLIENT_TO_SERVER || e.payload() == null) {
                                continue;
                            }
                            PacketTypeCommon t = PacketType.getById(PacketSide.CLIENT, ConnectionState.PLAY,
                                    ClientVersion.V_26_3, e.packetId());
                            if (t == PacketType.Play.Client.CLIENT_TICK_END) {
                                cs.onTickEnd(0);
                                shifted.onTickEnd(0);
                            } else if (t == PacketType.Play.Client.TELEPORT_CONFIRM) {
                                cs.onTeleportConfirm();
                                shifted.onTeleportConfirm();
                            } else if (t == PacketType.Play.Client.PLAYER_POSITION || t == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION
                                    || t == PacketType.Play.Client.PLAYER_ROTATION || t == PacketType.Play.Client.PLAYER_FLYING
                                    || t == PacketType.Play.Client.VEHICLE_MOVE) {
                                boolean pr = t == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION;
                                cs.onMove(pr);
                                shifted.onMove(pr);
                                if (pendingAttack) {
                                    // 模擬外掛：把這個 tick 的攻擊延到移動封包之後才送
                                    pendingAttack = false;
                                    if (shifted.isPost()) {
                                        moved++;
                                    }
                                }
                            } else if (ACTIONS.contains(t)) {
                                actions++;
                                if (cs.isPost()) {
                                    flagged++;
                                    System.out.printf("[post-flag] %s %s @%.1fs%n", f.getFileName(), t.getName(), e.timeMicros() / 1e6);
                                }
                                if (t == PacketType.Play.Client.ATTACK) {
                                    attacks++;
                                    pendingAttack = true;
                                }
                            }
                        }
                    }
                }
            }
        }
        System.out.printf("[post] %d 份、%d 個操作封包、觸發 %d 次；攻擊延到移動之後 %d/%d 次會觸發%n",
                files, actions, flagged, moved, attacks);
        assertEquals(0, flagged);
        assertTrue(moved > attacks * 0.9);
    }
}
