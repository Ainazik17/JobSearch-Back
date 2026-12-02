package job.search.kg.dto.request.user;

import job.search.kg.entity.ProEvent;
import job.search.kg.entity.Subscription;
import lombok.Data;

@Data
public class ProEventRequest {
    private ProEvent.Type event;
    private Subscription.PlanType planType;
}
