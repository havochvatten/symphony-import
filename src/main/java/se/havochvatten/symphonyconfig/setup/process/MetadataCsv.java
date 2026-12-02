package se.havochvatten.symphonyconfig.setup.process;

import org.apache.commons.cli.ParseException;
import org.apache.commons.csv.CSVRecord;
import se.havochvatten.symphonyconfig.setup.config.CSVSettings;
import se.havochvatten.symphonyconfig.setup.config.MetadataImportSettings;
import se.havochvatten.symphonyconfig.setup.model.SymphonyBand;
import se.havochvatten.symphonyconfig.setup.model.SymphonyCategory;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static se.havochvatten.symphonyconfig.setup.SymphonySetup.Util.tryParseInt;
import static se.havochvatten.symphonyconfig.setup.config.CSVSettings.getBOMSafeStream;

public class MetadataCsv extends MetadataBase {

    CSVSettings csvSettings;

    /**
     * Field name (lowercase, without surrounding spaces) to the header as written in the file. A
     * spreadsheet export may capitalise a header or leave a space after it; both still name the field.
     */
    private final Map<String, String> headersByField = new LinkedHashMap<>();
    private final Set<String> allFields = headersByField.keySet();

    public MetadataCsv(MetadataImportSettings settings, CSVSettings csvSettings) throws ParseException {
        super(settings);
        this.csvSettings = csvSettings;
        process();
    }

    @Override
    public boolean validate() {
        try (InputStream fs = getBOMSafeStream(this.settings.inputFilePath)) {
            Reader fsr = new InputStreamReader(fs, StandardCharsets.UTF_8);

            Iterable<CSVRecord> csvAll = csvSettings.getFormat().parse(fsr);
            for (String header : csvAll.iterator().next()) {
                String field = header.strip().toLowerCase(Locale.ROOT);
                String other = headersByField.putIfAbsent(field, header);
                if (other != null) {
                    validationErrors.add(String.format(
                        "The headers '%s' and '%s' both name the field '%s'.", other, header, field));
                }
            }

            return validationErrors.isEmpty() && validateFieldSet(allFields);
        } catch (IOException e) {
            validationErrors.add("Error reading input metadata file: " + this.settings.inputFilePath);
            return false;
        }
    }

    @Override
    public boolean collect() {
        try (InputStream fs = getBOMSafeStream(this.settings.inputFilePath)) {
            Reader fsr = new InputStreamReader(fs, StandardCharsets.UTF_8);

            Iterable<CSVRecord> csvBands = csvSettings.getFormat().withHeader().parse(fsr);
            for (CSVRecord csvBand : csvBands) {
                String cStr = value(csvBand, SYMPHONY_CATEGORY);
                SymphonyCategory c = getCategory(cStr);
                String bnStr = value(csvBand, BANDNUMBER);
                Integer bandNumber = tryParseInt(bnStr);

                if (validateBand(bandNumber, bnStr, c, cStr)) {
                    // The column is optional: an absent column is read as null, parsed as 'false'
                    SymphonyBand band = makeBand(bandNumber, value(csvBand, DEFAULT_SELECTED));

                    for (String field : allFields) {
                        if (field.equals(BANDNUMBER) ||
                            field.equals(DEFAULT_SELECTED) ||
                            field.equals(SYMPHONY_CATEGORY)) continue;

                        setMetaValueUnlessEmpty(band, field, value(csvBand, field));
                    }
                    if (allFields.contains(SYMPHONY_THEME)) {
                        checkTheme(c, bandNumber, value(csvBand, SYMPHONY_THEME));
                    }

                    bands.get(c).add(band);
                }
            }

        } catch (IOException e) {
            validationErrors.add("Error reading input metadata file: " + this.settings.inputFilePath);
            return false;
        }
        return validateThemes();
    }

    /** The record's value for a field, or null when the file has no column for it. */
    private String value(CSVRecord record, String field) {
        String header = headersByField.get(field);
        return header == null ? null : record.get(header);
    }
}
