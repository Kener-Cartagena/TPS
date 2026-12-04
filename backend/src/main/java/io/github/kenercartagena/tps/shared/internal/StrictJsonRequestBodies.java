package io.github.kenercartagena.tps.shared.internal;

import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.deser.jdk.StringDeserializer;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/**
 * JSON request bodies are strict, and refused with {@code 400 VALIDATION_FAILED} naming the
 * field, when:
 *
 * <ul>
 *   <li>they have a field the endpoint does not know, instead of ignoring it silently: a
 *       typo such as {@code "descripton"} would otherwise lose the value without anyone
 *       noticing;</li>
 *   <li>a text contains the NUL character ({@code U+0000}), which PostgreSQL cannot store:
 *       it would otherwise reach the database and fail there.</li>
 * </ul>
 *
 * <p>Only the bodies the API <em>receives</em> are strict: this changes the JSON converter
 * of Spring MVC, not the application's {@link JsonMapper}. TPS stays tolerant of extra
 * fields in what it reads from others (the payment provider's answers), which may add
 * fields at any time.
 *
 * <p>The converter is replaced once the list of converters is complete, so it does not
 * matter in which order the converters were configured. Only the plain JSON converter is:
 * subclasses with a narrower job keep theirs. Spring Data puts one at the very front of the
 * list (it only reads {@code @ProjectedPayload} interfaces); replaced by a general JSON
 * converter, it would also take the {@code byte[]} and {@code String} bodies meant for the
 * converters behind it, and the OpenAPI document would be sent as a quoted string.
 */
@Component
class StrictJsonRequestBodies implements WebMvcConfigurer {

    private final JsonMapper strictMapper;

    /** The detail of the field violation for a text with a NUL character. */
    static final String NUL_CHARACTER = "must not contain the NUL character";

    StrictJsonRequestBodies(JsonMapper jsonMapper) {
        this.strictMapper = jsonMapper.rebuild()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .addModule(new SimpleModule("tps-strict-text").addDeserializer(String.class, new NoNulStrings()))
                .build();
    }

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.configureMessageConvertersList(converters -> converters.replaceAll(
                converter -> converter.getClass() == JacksonJsonHttpMessageConverter.class
                        ? new JacksonJsonHttpMessageConverter(strictMapper) : converter));
    }

    /** Reads texts as usual, then refuses the ones with a NUL character. */
    private static final class NoNulStrings extends StringDeserializer {

        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) {
            String text = super.deserialize(parser, context);
            if (text != null && text.indexOf('\0') >= 0) {
                throw InvalidFormatException.from(parser, NUL_CHARACTER, text, String.class);
            }
            return text;
        }
    }
}
