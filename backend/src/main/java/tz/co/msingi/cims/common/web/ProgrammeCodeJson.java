package tz.co.msingi.cims.common.web;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.StdSerializer;
import tz.co.msingi.cims.common.ProgrammeCodes;

/** Every text in CIMS's JSON answers shows NACTVET's category code in place of CIMS's own programme code (b99). */
@Configuration
public class ProgrammeCodeJson {

    static final class Shown extends StdSerializer<String> {
        Shown() {
            super(String.class);
        }

        @Override
        public void serialize(String value, JsonGenerator gen, SerializationContext ctxt) {
            gen.writeString(ProgrammeCodes.scrub(value));
        }
    }

    @Bean
    JsonMapperBuilderCustomizer programmeCodesShown() {
        SimpleModule m = new SimpleModule("cims-programme-codes");
        m.addSerializer(String.class, new Shown());
        return b -> b.addModule(m);
    }
}
