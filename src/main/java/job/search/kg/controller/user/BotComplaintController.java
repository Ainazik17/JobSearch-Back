package job.search.kg.controller.user;

import job.search.kg.dto.moderation.ModerationDtos.ComplaintRequest;
import job.search.kg.dto.moderation.ModerationDtos.ComplaintResult;
import job.search.kg.service.moderation.ModerationService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** «Пожаловаться» на вакансию, анкету, задание, услугу, компанию или человека */
@RestController
@RequestMapping("/api/bot/complaints")
@RequiredArgsConstructor
public class BotComplaintController {

    private final ModerationService moderation;

    @PostMapping
    public ComplaintResult complain(@RequestParam Long telegramId, @RequestBody ComplaintRequest req) {
        return moderation.complain(telegramId, req);
    }
}
