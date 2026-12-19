package pvrlabs.marketreplay;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

// Caches one ObjectWriter per response type so root serializers are prefetched and
// reused across requests instead of repeating writer/serializer lookup per response.
final class CachedWriterJsonHttpMessageConverter extends JacksonJsonHttpMessageConverter {
    private final ConcurrentMap<JavaType, ObjectWriter> writers = new ConcurrentHashMap<>();

    CachedWriterJsonHttpMessageConverter(JsonMapper mapper) {
        super(mapper);
    }

    @Override
    protected ObjectWriter customizeWriter(ObjectWriter writer, JavaType javaType, MediaType contentType) {
        if (javaType == null) {
            return writer;
        }
        return writers.computeIfAbsent(javaType, type -> getMapper().writerFor(type));
    }
}
