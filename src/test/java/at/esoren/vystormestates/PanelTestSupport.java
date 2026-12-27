package at.esoren.vystormestates;

import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelContext;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.bukkit.entity.Player;

final class PanelTestSupport {
    static final String[] LANGUAGES = {"de", "en", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el"};
    static Lang lang() throws Exception {
        Map<String, String> files = new HashMap<>();
        for (String code : LANGUAGES) {
            try (var in = PanelTestSupport.class.getResourceAsStream("/lang/" + code + ".yml")) {
                files.put(code, new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return Lang.create("vystormestates", files);
    }
    static PanelContext context(Player player, String code) throws Exception {
        Lang lang = lang();
        PanelContext ctx = mock(PanelContext.class);
        when(ctx.player()).thenReturn(player);
        when(ctx.text(anyString(), any(Object[].class))).thenAnswer(call -> {
            Object[] args = call.getArguments();
            return lang.plain(code, (String) args[0], java.util.Arrays.copyOfRange(args, 1, args.length));
        });
        when(ctx.text(anyString())).thenAnswer(call -> lang.plain(code, call.getArgument(0)));
        return ctx;
    }
}
