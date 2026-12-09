package hr.kn.whosthat.notify;

import com.pengrad.telegrambot.TelegramBot;
import com.pengrad.telegrambot.request.SendPhoto;
import com.pengrad.telegrambot.response.SendResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TelegramNotifier implements Notifier {

    private static final Logger log = LoggerFactory.getLogger(TelegramNotifier.class);

    private final TelegramBot bot;
    private final long chatId;

    public TelegramNotifier(String token, long chatId) {
        this.bot = new TelegramBot(token);
        this.chatId = chatId;
    }

    @Override
    public void send(byte[] jpeg, String caption) {
        SendResponse response = bot.execute(new SendPhoto(chatId, jpeg).caption(caption));
        if (!response.isOk()) {
            // Like production: a rejected send still counts as notified (rate limit applies).
            log.error("Telegram error {}: {}", response.errorCode(), response.description());
        }
    }
}
