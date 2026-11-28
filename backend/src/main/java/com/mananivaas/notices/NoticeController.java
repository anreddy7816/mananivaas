package com.mananivaas.notices;

import com.mananivaas.notifications.NotificationJobs;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}")
public class NoticeController {
    private final NoticeService notices;
    private final ReminderService reminders;
    private final NotificationJobs jobs;

    public NoticeController(NoticeService notices, ReminderService reminders, NotificationJobs jobs) {
        this.notices = notices;
        this.reminders = reminders;
        this.jobs = jobs;
    }

    /** Residents: published notices. Staff with {@code all=true}: drafts and archived too. */
    @GetMapping("/notices")
    public List<NoticeService.NoticeView> list(@PathVariable UUID apartmentId, @RequestParam(defaultValue = "false") boolean all) {
        return notices.list(apartmentId, all);
    }

    @PostMapping("/notices")
    @ResponseStatus(HttpStatus.CREATED)
    public NoticeService.NoticeView create(@PathVariable UUID apartmentId, @Valid @RequestBody NoticeService.NoticeRequest req) {
        return notices.create(apartmentId, req);
    }

    @PatchMapping("/notices/{id}")
    public NoticeService.NoticeView update(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                           @Valid @RequestBody NoticeService.NoticeRequest req) {
        return notices.update(apartmentId, id, req);
    }

    @PostMapping("/notices/{id}/publish")
    public NoticeService.NoticeView publish(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                            @RequestBody(required = false) NoticeService.PublishRequest req) {
        return notices.publish(apartmentId, id, req == null ? new NoticeService.PublishRequest(null, false) : req);
    }

    @PostMapping("/notices/{id}/archive")
    public NoticeService.NoticeView archive(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return notices.archive(apartmentId, id);
    }

    /** Queues the reminders now and returns the counts (delivery happens in the background). */
    @PostMapping("/reminders")
    public ReminderService.ReminderResult remind(@PathVariable UUID apartmentId,
                                                 @Valid @RequestBody(required = false) ReminderService.ReminderRequest req) {
        return reminders.send(apartmentId, req);
    }

    @GetMapping("/notifications")
    public List<NotificationJobs.JobView> deliveryLog(@PathVariable UUID apartmentId, @RequestParam(required = false) Integer limit) {
        return jobs.list(apartmentId, limit);
    }
}
