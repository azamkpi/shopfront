package uz.azam.shopfront.bot;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageReplyMarkup;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.PhotoSize;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.webapp.WebAppInfo;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.azam.shopfront.config.BotProperties;
import uz.azam.shopfront.domain.Shop;
import uz.azam.shopfront.repo.ShopRepository;
import uz.azam.shopfront.service.CaptionParser;
import uz.azam.shopfront.service.MediaGroupBuffer;
import uz.azam.shopfront.service.ProductService;
import uz.azam.shopfront.service.ShopContext;
import uz.azam.shopfront.util.MoneyUtils;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
@Slf4j
public class UpdateHandler {

    private final TelegramClient telegramClient;
    private final BotProperties botProperties;
    private final ShopContext shopContext;
    private final ShopRepository shopRepository;
    private final MediaGroupBuffer mediaGroupBuffer;
    private final CaptionParser captionParser;
    private final ProductService productService;

    private final Map<Long, Long> awaitingPrice = new ConcurrentHashMap<>();

    public void handle(Update update) {
        if (update.hasCallbackQuery()) {
            handleCallback(update.getCallbackQuery());
            return;
        }
        if (!update.hasMessage()) return;

        Message message = update.getMessage();

        if (message.hasPhoto()) {
            handlePhoto(message);
            return;
        }

        if (message.hasText()) {
            handleText(message);
        }
    }

    private void handleCallback(CallbackQuery cq) {
        Long chatId = cq.getMessage().getChatId();

        if (!isAdmin(chatId)) {
            answerCallback(cq.getId(), "Ruxsat yo'q");
            return;
        }

        String[] parts = cq.getData().split(":");
        Long productId;
        try {
            productId = Long.parseLong(parts[1]);
        } catch (Exception e) {
            answerCallback(cq.getId(), "Noto'g'ri buyruq");
            return;
        }

        try {
            switch (parts[0]) {
                case "stock" -> {
                    boolean inStock = productService.toggleStock(productId);
                    answerCallback(cq.getId(), inStock ? "Sotuvda ✅" : "Tugagan 🚫");
                    editButtons(cq, productId, inStock, true);
                }
                case "hide" -> {
                    productService.setActive(productId, false);
                    answerCallback(cq.getId(), "Katalogdan olib tashlandi");
                    editButtons(cq, productId, false, false);
                }
                case "show" -> {
                    productService.setActive(productId, true);
                    answerCallback(cq.getId(), "Katalogga qaytarildi");
                    editButtons(cq, productId, true, true);
                }
                case "price" -> {
                    awaitingPrice.put(chatId, productId);
                    answerCallback(cq.getId(), "");
                    send(chatId, "💰 Yangi narxni yozing (masalan: 120000 yoki 120 ming).\n"
                            + "Bekor qilish uchun /cancel");
                }
                default -> answerCallback(cq.getId(), "Noma'lum buyruq");
            }
        } catch (Exception e) {
            log.error("Callback xatosi: {}", cq.getData(), e);
            answerCallback(cq.getId(), "Xatolik yuz berdi");
        }
    }

    private void answerCallback(String id, String text) {
        try {
            telegramClient.execute(AnswerCallbackQuery.builder()
                    .callbackQueryId(id).text(text).build());
        } catch (TelegramApiException e) {
            log.error("Callback javobi ketmadi", e);
        }
    }

    private void handlePhoto(Message message) {
        Long chatId = message.getChatId();

        if (!isAdmin(chatId)) {
            send(chatId, "Faqat admin mahsulot qo'sha oladi.");
            return;
        }

        List<PhotoSize> sizes = message.getPhoto();

        // eng katta o'lchamdagi rasmni olamiz
        PhotoSize large = sizes.stream()
                .max(Comparator.comparing(PhotoSize::getFileSize))
                .orElseThrow();

        // katalog uchun: 400px atrofidagi eng yaqin o'lcham
        PhotoSize thumb = sizes.stream()
                .filter(s -> s.getWidth() >= 320)
                .min(Comparator.comparing(PhotoSize::getWidth))
                .orElse(large);

        var ref = new MediaGroupBuffer.PhotoRef(large.getFileId(), large.getFileUniqueId(), thumb.getFileId());
        String groupKey = message.getMediaGroupId() != null
                ? message.getMediaGroupId()
                : "single-" + message.getMessageId();

        mediaGroupBuffer.add(groupKey, chatId, ref, message.getCaption(),
                batch -> saveProduct(batch));
    }

    private void saveProduct(MediaGroupBuffer.Batch batch) {
        Long chatId = batch.getChatId();

        if (batch.getCaption() == null) {
            send(chatId, "❗️ Rasmga izoh yozmadingiz.\n\nFormat:\nNomi\nNarxi\n#kategoriya\nTavsif");
            return;
        }

        try {
            var parsed = captionParser.parse(batch.getCaption());
            var product = productService.create(parsed, batch.getPhotos());

            String priceText = parsed.negotiable()
                    ? "Kelishiladi"
                    : (parsed.price() != null ? MoneyUtils.format(parsed.price()) : "Ko'rsatilmagan");

            String text = """
                    ✅ Qo'shildi

                    📦 %s
                    💰 %s
                    🖼 %d ta rasm
                    """.formatted(product.getName(), priceText, batch.getPhotos().size());

            try {
                telegramClient.execute(SendMessage.builder()
                        .chatId(chatId)
                        .text(text)
                        .replyMarkup(buildKeyboard(product.getId(), true, true))
                        .build());
            } catch (TelegramApiException e) {
                log.error("Xabar yuborilmadi", e);
            }

            /*send(chatId, """
                    ✅ Qo'shildi

                    📦 %s
                    💰 %s
                    🖼 %d ta rasm
                    🆔 %d
                    """.formatted(product.getName(), priceText,
                    batch.getPhotos().size(), product.getId()));*/

        } catch (Exception e) {
            log.error("Mahsulot saqlanmadi", e);
            send(chatId, "❌ Xato: " + e.getMessage());
        }
    }

    private boolean isAdmin(Long chatId) {
        Long adminId = shopContext.shop().getAdminChatId();
        return adminId != null && adminId.equals(chatId);
    }

    private void handleText(Message message) {
        Long chatId = message.getChatId();
        String text = message.getText().trim();

        log.debug("Xabar: chatId={}, text={}", chatId, text);

        if (text.equals("/cancel")) {
            awaitingPrice.remove(chatId);
            send(chatId, "Bekor qilindi.");
            return;
        }

        Long pendingId = awaitingPrice.get(chatId);
        if (pendingId != null) {
            BigDecimal price = captionParser.parsePriceOnly(text);
            if (price == null) {
                send(chatId, "❌ Narxni tushunmadim. Masalan: 120000 yoki 120 ming\n/cancel");
                return;
            }
            productService.updatePrice(pendingId, price);
            awaitingPrice.remove(chatId);
            send(chatId, "✅ Narx yangilandi: " + MoneyUtils.format(price));
            return;
        }

        if (text.startsWith("/find ")) {
            String q = text.substring(6).trim();
            if (q.length() < 2) {
                send(chatId, "Kamida 2 ta harf yozing. Masalan: /find феремон");
                return;
            }
            sendProductList(chatId, productService.search(q, 10));
            return;
        }

        if (text.startsWith("/start")) {
            handleStart(chatId);
        } else if (text.equals("/admin")) {
            handleAdminClaim(chatId);
        } else if (text.equals("/help")) {
            sendHelp(chatId);
        } else if (text.equals("/list")) {
            sendProductList(chatId, productService.recentProducts(10));
        } else {
            send(chatId, "Buyruqni tushunmadim, /help ni bosing.");
        }
    }

    private void sendHelp(Long chatId) {
        send(chatId, """
                📝 Mahsulot qo'shish

                Rasm(lar)ni tashlang va izohga yozing:

                Dior Sauvage EDP 100ml
                650000
                #erkaklar
                Original Fransiya, uzoq hidi bor

                Qoidalar:
                • 1-qator — mahsulot nomi
                • Raqamli qator — narx
                • "kelishiladi" — narx kelishiladi
                • #teg — kategoriya
                • Qolgani — tavsif
                """);
    }

    private void sendProductList(Long chatId, List<ProductService.ProductSummary> products) {
        if (products.isEmpty()) {
            send(chatId, "Mahsulot yo'q.");
            return;
        }

        for (var p : products) {
            String text = "📦 " + p.name()
                    + "\n💰 " + MoneyUtils.format(p.price())
                    + (p.active() ? "" : "\n🗑 Yashirilgan")
                    + (p.inStock() ? "" : "\n🚫 Tugagan");

            try {
                telegramClient.execute(SendMessage.builder()
                        .chatId(chatId).text(text)
                        .replyMarkup(buildKeyboard(p.id(), p.inStock(), p.active()))
                        .build());
            } catch (TelegramApiException e) {
                log.error("Ro'yxat yuborilmadi", e);
            }
        }
    }

    private InlineKeyboardMarkup buildKeyboard(Long productId, boolean inStock, boolean active) {
        var stockBtn = InlineKeyboardButton.builder()
                .text(inStock ? "🚫 Tugadi" : "✅ Bor")
                .callbackData("stock:" + productId)
                .build();

        var priceBtn = InlineKeyboardButton.builder()
                .text("💰 Narx")
                .callbackData("price:" + productId)
                .build();

        var visBtn = InlineKeyboardButton.builder()
                .text(active ? "🗑 Yashirish" : "↩️ Qaytarish")
                .callbackData((active ? "hide:" : "show:") + productId)
                .build();

        return InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(stockBtn, priceBtn))
                .keyboardRow(new InlineKeyboardRow(visBtn))
                .build();
    }

    private void editButtons(CallbackQuery cq, Long productId, boolean inStock, boolean active) {
        try {
            telegramClient.execute(EditMessageReplyMarkup.builder()
                    .chatId(cq.getMessage().getChatId())
                    .messageId(cq.getMessage().getMessageId())
                    .replyMarkup(buildKeyboard(productId, inStock, active))
                    .build());
        } catch (TelegramApiException e) {
            log.error("Tugmalar yangilanmadi", e);
        }
    }

    private void handleStart(Long chatId) {
        Shop shop = shopContext.shop();
        String welcome = shop.getWelcomeText() != null
                ? shop.getWelcomeText()
                : "Xush kelibsiz!";
        String text = "🛍 " + shop.getTitle() + "\n\n" + welcome;

        String webAppUrl = botProperties.getWebAppUrl();
        if (webAppUrl == null || webAppUrl.isBlank()) {
            send(chatId, text + "\n\nKatalog linki hozircha sozlanmagan.");
            return;
        }
        if (!webAppUrl.startsWith("https://")) {
            log.error("BOT_WEBAPP_URL HTTPS URL bo'lishi kerak");
            send(chatId, text + "\n\nKatalog linki noto'g'ri sozlangan.");
            return;
        }

        var openButton = InlineKeyboardButton.builder()
                .text("🛍 Katalogni ochish")
                .webApp(WebAppInfo.builder().url(webAppUrl).build())
                .build();
        var keyboard = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(openButton))
                .build();

        try {
            telegramClient.execute(SendMessage.builder()
                    .chatId(chatId)
                    .text(text)
                    .replyMarkup(keyboard)
                    .build());
        } catch (TelegramApiException e) {
            log.error("Mini App tugmasi yuborilmadi", e);
        }
    }

    private void handleAdminClaim(Long chatId) {
        Shop shop = shopContext.shop();

        if (shop.getAdminChatId() == null) {
            shop.setAdminChatId(chatId);
            shopRepository.save(shop);
            send(chatId, "✅ Siz admin sifatida ro'yxatdan o'tdingiz.\nChat ID: " + chatId);
            log.info("Admin belgilandi: chatId={}", chatId);
        } else if (shop.getAdminChatId().equals(chatId)) {
            send(chatId, "Siz allaqachon adminsiz.");
        } else {
            send(chatId, "Bu do'konning admini allaqachon belgilangan.");
        }

        shopContext.refresh();
    }

    private void send(Long chatId, String text) {
        if (chatId == null) {
            log.warn("chatId null, xabar yuborilmadi");
        }
        try {
            telegramClient.execute(SendMessage.builder()
                    .chatId(chatId)
                    .text(text)
                    .build());
        } catch (TelegramApiException e) {
            log.error("Xabar yuborilmadi: chatId={}", chatId, e);
        }
    }

}
