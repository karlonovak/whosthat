package hr.kn.whosthat.notify;

import com.pengrad.telegrambot.TelegramBot;
import com.pengrad.telegrambot.request.SendPhoto;
import com.pengrad.telegrambot.response.SendResponse;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import okhttp3.Dns;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the snapshot to a Telegram chat. A send is bounded (the library default lets a stalled connection block the
 * motion loop for 75 s) and a network failure is retried once straight away; if the retry fails too, the exception
 * propagates so the rate limiter does not start its window and the next detection tries again.
 */
public class TelegramNotifier implements Notifier {

    private static final Logger log = LoggerFactory.getLogger(TelegramNotifier.class);

    static final String API_URL = "https://api.telegram.org/bot";
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(20);
    static final Duration CALL_TIMEOUT = Duration.ofSeconds(30);
    private static final int ATTEMPTS = 2;

    private final TelegramBot bot;
    private final long chatId;

    public TelegramNotifier(String token, long chatId) {
        this(token, chatId, API_URL, READ_TIMEOUT);
    }

    TelegramNotifier(String token, long chatId, String apiUrl, Duration readTimeout) {
        OkHttpClient http = new OkHttpClient.Builder()
                .connectTimeout(CONNECT_TIMEOUT)
                .readTimeout(readTimeout)
                .writeTimeout(readTimeout)
                .callTimeout(CALL_TIMEOUT)
                .dns(TelegramNotifier::preferIpv4)
                .build();
        this.bot = new TelegramBot.Builder(token).apiUrl(apiUrl).okHttpClient(http).build();
        this.chatId = chatId;
    }

    /** The server has no IPv6 route; trying an IPv6 address first only adds a failure to every error. */
    static List<InetAddress> preferIpv4(String host) throws java.net.UnknownHostException {
        List<InetAddress> all = Dns.SYSTEM.lookup(host);
        List<InetAddress> v4 = all.stream().filter(a -> a instanceof Inet4Address).toList();
        return v4.isEmpty() ? all : v4;
    }

    @Override
    public void send(byte[] jpeg, String caption) {
        for (int attempt = 1; ; attempt++) {
            SendResponse response;
            try {
                response = bot.execute(new SendPhoto(chatId, jpeg).caption(caption));
            } catch (RuntimeException e) {
                if (attempt >= ATTEMPTS) {
                    throw e;
                }
                log.warn("Telegram send failed ({}), retrying", e.getCause() != null ? e.getCause() : e);
                continue;
            }
            if (!response.isOk()) {
                // Like production: a rejected send still counts as notified (rate limit applies), no retry.
                log.error("Telegram error {}: {}", response.errorCode(), response.description());
            }
            return;
        }
    }
}
