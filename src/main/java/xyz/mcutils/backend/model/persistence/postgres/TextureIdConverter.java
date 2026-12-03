package xyz.mcutils.backend.model.persistence.postgres;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import xyz.mcutils.backend.common.TextureIds;

/**
 * Stores texture id strings as their 32 byte binary form so the skin and cape tables and their
 * unique indexes hold half the bytes.
 */
@Converter
public class TextureIdConverter implements AttributeConverter<String, byte[]> {
    @Override
    public byte[] convertToDatabaseColumn(String textureId) {
        return TextureIds.toBytes(textureId);
    }

    @Override
    public String convertToEntityAttribute(byte[] bytes) {
        return TextureIds.fromBytes(bytes);
    }
}
