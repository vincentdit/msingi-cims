package tz.co.msingi.cims.platform.infra;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@link JobBus} on Kafka: a job is a message on {@code cims.jobs} keyed by the college, so one college's jobs keep their order and
 * different colleges' jobs run side by side; each consumer takes one job at a time and commits it once done. When the broker cannot
 * take a job, it runs on this server instead, so a broker outage never loses work. Active when {@code cims.kafka.enabled=true}.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "cims.kafka", name = "enabled", havingValue = "true")
public class KafkaJobBus implements JobBus {

    private static final String SEP = "\u001f";

    private final String servers, topic, group;
    private final int consumers;
    private final JobRunner runner;
    private final KafkaProducer<String, String> producer;
    private final ExecutorService fallback = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cims-job-fallback");
        t.setDaemon(true);
        return t;
    });
    private final List<KafkaConsumer<String, String>> running = new ArrayList<>();
    private final ExecutorService loops;
    private final AtomicBoolean started = new AtomicBoolean();
    private volatile boolean stopping;

    public KafkaJobBus(JobRunner runner, @Value("${cims.kafka.bootstrap-servers:kafka:9092}") String servers,
                       @Value("${cims.kafka.topic:cims.jobs}") String topic, @Value("${cims.kafka.group:cims-backend}") String group,
                       @Value("${cims.jobs.workers:2}") int consumers) {
        this.runner = runner;
        this.servers = servers;
        this.topic = topic;
        this.group = group;
        this.consumers = Math.max(1, consumers);
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, servers);
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.ACKS_CONFIG, "all");
        p.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        p.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, "5000");
        p.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, "15000");
        p.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, "10000");
        this.producer = new KafkaProducer<>(p);
        this.loops = Executors.newFixedThreadPool(this.consumers, r -> {
            Thread t = new Thread(r, "cims-job-kafka");
            t.setDaemon(true);
            return t;
        });
        log.info("Background jobs: Kafka at {} topic {}", servers, topic);
    }

    /** Consumers start once the application is up, so a job never runs before the handlers exist. */
    @EventListener(ContextRefreshedEvent.class)
    public void start() {
        if (!started.compareAndSet(false, true)) return;
        ensureTopic();
        for (int i = 0; i < consumers; i++) loops.submit(this::consume);
    }

    @PreDestroy
    void stop() {
        stopping = true;
        synchronized (running) {
            running.forEach(KafkaConsumer::wakeup);
        }
        loops.shutdown();
        try {
            loops.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        producer.close(Duration.ofSeconds(5));
        fallback.shutdownNow();
    }

    @Override
    public void publish(String kind, TenantContext.TenantInfo tenant, String payload) {
        String value = kind + SEP + tenant.id() + SEP + tenant.code() + SEP + (payload == null ? "" : payload);
        try {
            producer.send(new ProducerRecord<>(topic, String.valueOf(tenant.id()), value)).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("Kafka did not take job {} for {} ({}); running it on this server", kind, tenant.code(), e.getMessage());
            fallback.submit(() -> runner.run(kind, tenant, payload));
        }
    }

    @Override
    public String mode() {
        return "KAFKA";
    }

    private void ensureTopic() {
        Properties p = new Properties();
        p.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, servers);
        p.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, "10000");
        try (Admin admin = Admin.create(p)) {
            admin.createTopics(List.of(new NewTopic(topic, 6, (short) 1))).all().get(15, TimeUnit.SECONDS);
            log.info("Kafka topic {} made", topic);
        } catch (Exception e) {
            if (!(e.getCause() instanceof TopicExistsException)) log.warn("Kafka topic {} not checked: {}", topic, e.getMessage());
        }
    }

    private void consume() {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, servers);
        p.put(ConsumerConfig.GROUP_ID_CONFIG, group);
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, "1");
        // a pull of a whole year from NACTVET can take long: the consumer stays in the group meanwhile
        p.put(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG, String.valueOf(Duration.ofHours(3).toMillis()));
        while (!stopping) {
            KafkaConsumer<String, String> c = null;
            try {
                c = new KafkaConsumer<>(p);
                synchronized (running) {
                    running.add(c);
                }
                c.subscribe(List.of(topic));
                while (!stopping) {
                    for (ConsumerRecord<String, String> r : c.poll(Duration.ofSeconds(2))) {
                        String[] parts = r.value().split(SEP, 4);
                        if (parts.length == 4) {
                            runner.run(parts[0], new TenantContext.TenantInfo(Long.parseLong(parts[1]), parts[2]), parts[3]);
                        } else {
                            log.warn("Kafka job message not understood at offset {}", r.offset());
                        }
                        c.commitSync(Map.of(new org.apache.kafka.common.TopicPartition(r.topic(), r.partition()),
                                new org.apache.kafka.clients.consumer.OffsetAndMetadata(r.offset() + 1)));
                    }
                }
            } catch (WakeupException e) {
                if (stopping) return;
            } catch (RuntimeException e) {
                log.warn("Kafka job consumer stopped ({}); starting again in 10 seconds", e.getMessage());
                try {
                    Thread.sleep(10_000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            } finally {
                if (c != null) {
                    synchronized (running) {
                        running.remove(c);
                    }
                    try {
                        c.close(Duration.ofSeconds(5));
                    } catch (RuntimeException ignored) {
                        // closing anyway
                    }
                }
            }
        }
    }
}
