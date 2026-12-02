package job.search.kg.controller.user;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import job.search.kg.dto.support.SupportDtos.*;
import job.search.kg.service.support.SupportService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/** Техподдержка в Mini App. telegramId в пути проверяется WebAppAuthInterceptor. */
@RestController
@RequestMapping("/api/bot/support")
@RequiredArgsConstructor
@Tag(name = "Bot Support")
public class BotSupportController {

    private final SupportService service;

    @GetMapping("/{telegramId}/info")
    @Operation(summary = "Категории, контакт в Telegram, непрочитанные ответы")
    public SupportInfo info(@PathVariable Long telegramId) {
        return service.info(telegramId);
    }

    @PostMapping(value = "/{telegramId}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Загрузить скриншот / фото / видео, вернёт ключ для обращения")
    public Uploaded upload(@PathVariable Long telegramId, @RequestParam("file") MultipartFile file) throws Exception {
        return service.upload(telegramId, file);
    }

    @PostMapping("/{telegramId}/tickets")
    public TicketView create(@PathVariable Long telegramId, @RequestBody CreateTicketRequest req) {
        return service.create(telegramId, req);
    }

    @GetMapping("/{telegramId}/tickets")
    public List<TicketSummary> list(@PathVariable Long telegramId) {
        return service.list(telegramId);
    }

    @GetMapping("/{telegramId}/tickets/{id}")
    public TicketView get(@PathVariable Long telegramId, @PathVariable Long id) {
        return service.get(telegramId, id);
    }

    @PostMapping("/{telegramId}/tickets/{id}/messages")
    public TicketView reply(@PathVariable Long telegramId, @PathVariable Long id, @RequestBody MessageRequest req) {
        return service.reply(telegramId, id, req);
    }

    @PostMapping("/{telegramId}/tickets/{id}/reopen")
    public TicketView reopen(@PathVariable Long telegramId, @PathVariable Long id,
                             @RequestBody(required = false) MessageRequest req) {
        return service.reopen(telegramId, id, req);
    }

    @PostMapping("/{telegramId}/tickets/{id}/rate")
    public TicketView rate(@PathVariable Long telegramId, @PathVariable Long id, @RequestBody RateRequest req) {
        return service.rate(telegramId, id, req);
    }
}
