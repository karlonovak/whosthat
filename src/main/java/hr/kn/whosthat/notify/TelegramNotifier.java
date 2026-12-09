package hr.kn.whosthat.notify;

import com.pengrad.telegrambot.TelegramBot;
import com.pengrad.telegrambot.request.SendPhoto;
import com.pengrad.telegrambot.response.SendResponse;

public class TelegramNotifier implements Notifier {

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
            throw new IllegalStateException(
                    "Telegram error " + response.errorCode() + ": " + response.description());
        }
    }
}
