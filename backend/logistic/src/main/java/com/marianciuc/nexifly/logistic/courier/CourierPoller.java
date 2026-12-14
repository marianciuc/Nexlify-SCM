package com.marianciuc.nexifly.logistic.courier;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Reads the state of live courier parcels (WS-7 spec §5.5). ShipX tracking is off in the sandbox and creation is
 * asynchronous, so the platform asks: at most {@code batch} parcels per run, each with its own exponential delay
 * ({@code next_poll_at}), and a parcel stops being polled when it ends or after {@code max-attempts} unchanged answers.
 */
@Component
public class CourierPoller {

    private final CourierService service;
    private final CourierProperties props;

    public CourierPoller(CourierService service, CourierProperties props) {
        this.service = service;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${logistics.courier.poll.interval:PT10S}", initialDelayString = "PT20S")
    @SchedulerLock(name = "logistic-courier-poll", lockAtMostFor = "PT5M", lockAtLeastFor = "PT2S")
    public void run() {
        if (props.poll().enabled()) {
            service.pollDue();
        }
    }
}
