package app.stow.client.helpers

import app.stow.api.StowJson
import app.stow.api.helper.HelperPlan
import app.stow.client.helper.HelperPlanFixtures
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode

/** What the helper sees, on [FakeHelpersServer]; it is not tied to the helper there. */
class FakePreview {
    var answer: Pair<HttpStatusCode, String> = of(HelperPlanFixtures.plan())

    /** The session token each request came with. */
    val askedWith = mutableListOf<String?>()

    fun answer(request: HttpRequestData): Pair<HttpStatusCode, String> {
        askedWith += request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")
        return answer
    }

    companion object {
        fun of(plan: HelperPlan): Pair<HttpStatusCode, String> = HttpStatusCode.OK to StowJson.encodeToString(plan)
    }
}
