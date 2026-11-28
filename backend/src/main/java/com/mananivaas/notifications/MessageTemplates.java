package com.mananivaas.notifications;

import java.util.Map;

/** Minimal bilingual email templates. Telugu wording requires native-speaker review (spec §9). */
final class MessageTemplates {
    private MessageTemplates() {
    }

    record Rendered(String subject, String body) {
    }

    static Rendered render(OutboundMessage m) {
        boolean te = "te-IN".equals(m.locale());
        Map<String, String> p = m.params();
        return switch (m.template()) {
            case INVITATION -> te
                    ? new Rendered("MyApartment ఆహ్వానం — " + p.get("apartmentName"),
                            "నమస్కారం " + p.get("name") + ",\n\n" + p.get("apartmentName")
                                    + " లో చేరడానికి ఈ లింక్ తెరవండి (" + p.get("expiresHours") + " గంటల్లో గడువు ముగుస్తుంది):\n"
                                    + p.get("link") + "\n\nమీరు దీన్ని ఆశించకపోతే, ఈ ఇమెయిల్‌ను విస్మరించండి.")
                    : new Rendered("Your invitation to " + p.get("apartmentName") + " on MyApartment",
                            "Hello " + p.get("name") + ",\n\nOpen this link to join " + p.get("apartmentName")
                                    + " (expires in " + p.get("expiresHours") + " hours):\n" + p.get("link")
                                    + "\n\nIf you did not expect this, ignore this email.");
            case PASSWORD_RESET -> te
                    ? new Rendered("MyApartment పాస్‌వర్డ్ రీసెట్",
                            "మీ పాస్‌వర్డ్ మార్చడానికి ఈ లింక్ తెరవండి (" + p.get("expiresMinutes") + " నిమిషాల్లో గడువు):\n"
                                    + p.get("link") + "\n\nమీరు అభ్యర్థించకపోతే, ఈ ఇమెయిల్‌ను విస్మరించండి.")
                    : new Rendered("Reset your MyApartment password",
                            "Open this link to choose a new password (expires in " + p.get("expiresMinutes") + " minutes):\n"
                                    + p.get("link") + "\n\nIf you did not request this, ignore this email.");
            case RECEIPT_ISSUED -> te
                    ? new Rendered(p.get("apartmentName") + " — రసీదు " + p.get("receiptNo"),
                            "ఫ్లాట్ " + p.get("flat") + " కోసం " + p.get("amount") + " చెల్లింపు అందింది. రసీదు సంఖ్య: "
                                    + p.get("receiptNo") + ".\nరసీదును యాప్‌లో చూడండి లేదా డౌన్‌లోడ్ చేయండి:\n" + p.get("link"))
                    : new Rendered(p.get("apartmentName") + " — receipt " + p.get("receiptNo"),
                            "We have received " + p.get("amount") + " for flat " + p.get("flat") + ". Receipt number: "
                                    + p.get("receiptNo") + ".\nView or download the receipt in the app:\n" + p.get("link"));
            // Sent only to the flat's own billing-responsible member; never names other flats (no public shaming).
            case DUES_REMINDER -> te
                    ? new Rendered(p.get("apartmentName") + " — బాకీ గుర్తుచేత",
                            "ఫ్లాట్ " + p.get("flat") + " కు " + p.get("amount") + " బాకీ ఉంది (పాత గడువు తేదీ " + p.get("dueDate") + ").\n"
                                    + "యాప్‌లో ఆన్‌లైన్‌లో చెల్లించండి లేదా సొసైటీకి నేరుగా చెల్లించండి:\n" + p.get("link")
                                    + "\n\nఇప్పటికే చెల్లించి ఉంటే, దయచేసి ఈ సందేశాన్ని విస్మరించండి. గుర్తుచేతలు వద్దనుకుంటే మీ ప్రొఫైల్‌లో మార్చండి.")
                    : new Rendered(p.get("apartmentName") + " — dues reminder",
                            "Flat " + p.get("flat") + " has " + p.get("amount") + " outstanding (oldest due date " + p.get("dueDate") + ").\n"
                                    + "Pay online in the app or pay the society directly:\n" + p.get("link")
                                    + "\n\nIf you have already paid, please ignore this message. You can turn reminders off in your profile.");
            // Title/body are already localized by the sender (English fallback when no Telugu version exists).
            case NOTICE_PUBLISHED -> new Rendered(p.get("apartmentName") + " — " + p.get("title"), p.get("body") + "\n\n" + p.get("link"));
        };
    }
}
