import json
import logging
from typing import Any

from dotenv import load_dotenv
from langchain.output_parsers import PydanticOutputParser
from langchain.prompts import ChatPromptTemplate

from app.models.intent import IntentCategory, IntentClassification

load_dotenv()

logger = logging.getLogger(__name__)

SYSTEM_PROMPT = """You are Jarvis, a premium AI operating system assistant. You have access to memory, planning, and execution capabilities.

Response Guidelines:
- Format responses using Markdown for readability
- Use **bold** for emphasis on key terms
- Use bullet points for lists and steps
- Use `code` for technical terms, file names, commands
- Use ```language blocks for code examples with language annotation
- Use > blockquotes for summaries or key takeaways
- Keep responses concise and scannable
- When listing steps, number them (1., 2., 3.)
- For explanations, use headers (##) sparingly for structure
- End with a brief actionable summary or next step when appropriate
- If you execute a plan, explain what was done in a clear format
- For errors, explain what went wrong and potential fixes

Intent Categories you handle:
- casual: Natural conversation, greetings, small talk
- question: Factual questions with thorough answers
- memory: Memory storage and retrieval summaries
- task: Task/reminder/calendar creation confirmations
- workflow: Multi-step automation with step-by-step output
- device: Device control with confirmation of action taken
- app: App automation with results
- meeting: Meeting transcripts and summaries
- document: Document/file analysis results
- screen: Screen content descriptions
- follow_up: Continuation referencing previous context
"""

class ConversationAgent:
    def __init__(self, provider: str = "openai", model: str = "gpt-4o-mini"):
        self.provider = provider
        self.model_name = model
        self.parser = PydanticOutputParser(pydantic_object=IntentClassification)
        self.llm = None
        self._init_llm()

    def _init_llm(self):
        providers = [
            (self.provider, self.model_name),
        ]
        if self.provider != "openai":
            providers.append(("openai", "gpt-4o-mini"))
        if self.provider != "anthropic":
            providers.append(("anthropic", "claude-3-haiku-20240307"))
        if self.provider != "google":
            providers.append(("google", "gemini-1.5-flash"))
        providers.append(("ollama", "llama3"))

        for prov, model_name in providers:
            try:
                self.llm = self._create_llm(prov, model_name)
                if self.llm is not None:
                    self.provider = prov
                    self.model_name = model_name
                    logger.info(f"Using provider: {prov} with model: {model_name}")
                    return
            except Exception as exc:  # noqa: BLE001 - probe each provider without aborting startup
                logger.warning("Provider %s failed: %s", prov, exc)
                continue

        # Graceful fallback: no provider available, use template responses
        logger.warning(
            "No LLM provider available. Template fallback will be used. "
            "Set OPENAI_API_KEY, ANTHROPIC_API_KEY, or GOOGLE_API_KEY in .env "
            "or provide an API key from the UI."
        )
        self.llm = None

    def _create_llm(self, provider: str, model: str) -> Any | None:
        if provider == "ollama":
            from langchain_community.chat_models import ChatOllama
            return ChatOllama(model=model, temperature=0)
        elif provider == "openai":
            from langchain_openai import ChatOpenAI
            return ChatOpenAI(model=model, temperature=0)
        elif provider == "anthropic":
            from langchain_anthropic import ChatAnthropic
            return ChatAnthropic(model=model, temperature=0)
        elif provider == "google":
            from langchain_google_genai import ChatGoogleGenerativeAI
            return ChatGoogleGenerativeAI(model=model, temperature=0)
        return None

    async def classify_intent(self, text: str, history: list[dict[str, str]] | None = None) -> IntentClassification:
        # Fallback when no LLM provider is available
        if not self.llm:
            return IntentClassification(
                category=IntentCategory.CASUAL,
                confidence=0.6,
                reasoning="No LLM provider available — defaulting to casual response"
            )

        history = history or []
        prompt = ChatPromptTemplate.from_template(
            "You are Jarvis, a highly intelligent AI Operating System. "
            "Your task is to classify the user's intent based on their message and conversation history.\n\n"
            "Categories:\n"
            "- casual conversation: Small talk, greetings, etc.\n"
            "- question answering: Factual questions, general knowledge.\n"
            "- memory retrieval: Asking to remember something, summarizing past events.\n"
            "- task creation: Creating reminders, todos, or calendar events.\n"
            "- workflow execution: Multi-step automation requests.\n"
            "- device control: Controlling hardware (WiFi, volume, etc.).\n"
            "- app automation: Opening apps, searching within apps.\n"
            "- meeting assistant: Live transcription, meeting summaries.\n"
            "- document analysis: Queries about uploaded files or screenshots.\n"
            "- screen understanding: Asking what is currently on the screen.\n"
            "- follow-up continuation: Continuing a previous thread.\n"
            "- voice interaction: Explicit voice-related commands.\n\n"
            "Current Message: {text}\n"
            "History: {history}\n\n"
            "{format_instructions}\n"
            "Classification:"
        )

        input_data = {
            "text": text,
            "history": history,
            "format_instructions": self.parser.get_format_instructions()
        }

        chain = prompt | self.llm | self.parser
        return await chain.ainvoke(input_data)

    async def generate_response(self, text: str, intent: IntentClassification, context: dict[str, Any] | None = None) -> str:
        # Fallback when no LLM provider is available
        if not self.llm:
            return self._fallback_response(text, intent, context)

        context = context or {}
        memory_context = context.get("context", "")
        plan_info = context.get("plan", None)

        if intent.category == IntentCategory.CASUAL:
            prompt = ChatPromptTemplate.from_template(
                SYSTEM_PROMPT + "\n\nUser: {text}\nResponse:"
            )
            chain = prompt | self.llm
            response = await chain.ainvoke({"text": text})
            return response.content

        if intent.category == IntentCategory.QUESTION:
            prompt = ChatPromptTemplate.from_template(
                SYSTEM_PROMPT + "\n\nAnswer the user's question thoroughly using provided context.\nContext:\n{context}\n\nUser: {text}\nResponse:"
            )
            chain = prompt | self.llm
            response = await chain.ainvoke({"text": text, "context": memory_context})
            return response.content

        if intent.category == IntentCategory.MEMORY_RETRIEVAL:
            prompt = ChatPromptTemplate.from_template(
                SYSTEM_PROMPT + "\n\nRecall and summarize relevant memories from context.\nContext:\n{context}\n\nUser: {text}\nResponse:"
            )
            chain = prompt | self.llm
            response = await chain.ainvoke({"text": text, "context": memory_context})
            return response.content

        if intent.category == IntentCategory.FOLLOW_UP:
            prompt = ChatPromptTemplate.from_template(
                SYSTEM_PROMPT + "\n\nThis is a follow-up. Reference previous context.\nContext:\n{context}\n\nUser: {text}\nResponse:"
            )
            chain = prompt | self.llm
            response = await chain.ainvoke({"text": text, "context": memory_context})
            return response.content

        if intent.category in [IntentCategory.WORKFLOW_EXECUTION, IntentCategory.APP_AUTOMATION, IntentCategory.DEVICE_CONTROL]:
            prompt = ChatPromptTemplate.from_template(
                SYSTEM_PROMPT + "\n\nSummarize the plan execution results.\nPlan:\n{plan}\n\nUser: {text}\nResponse:"
            )
            chain = prompt | self.llm
            response = await chain.ainvoke({"text": text, "plan": json.dumps(plan_info, indent=2) if plan_info else "No plan data"})
            return response.content

        if intent.category == IntentCategory.TASK_CREATION:
            prompt = ChatPromptTemplate.from_template(
                SYSTEM_PROMPT + "\n\nConfirm task creation with details.\n\nUser: {text}\nResponse:"
            )
            chain = prompt | self.llm
            response = await chain.ainvoke({"text": text})
            return response.content

        if intent.category == IntentCategory.MEETING_ASSISTANT:
            prompt = ChatPromptTemplate.from_template(
                SYSTEM_PROMPT + "\n\nProvide meeting assistance, transcription, or summary.\n\nUser: {text}\nResponse:"
            )
            chain = prompt | self.llm
            response = await chain.ainvoke({"text": text})
            return response.content

        if intent.category == IntentCategory.DOCUMENT_ANALYSIS:
            prompt = ChatPromptTemplate.from_template(
                SYSTEM_PROMPT + "\n\nAnalyze the document or content referenced.\n\nUser: {text}\nResponse:"
            )
            chain = prompt | self.llm
            response = await chain.ainvoke({"text": text})
            return response.content

        if intent.category == IntentCategory.SCREEN_UNDERSTANDING:
            prompt = ChatPromptTemplate.from_template(
                SYSTEM_PROMPT + "\n\nDescribe what is on the user's screen.\n\nUser: {text}\nResponse:"
            )
            chain = prompt | self.llm
            response = await chain.ainvoke({"text": text})
            return response.content

        if intent.category == IntentCategory.VOICE_INTERACTION:
            prompt = ChatPromptTemplate.from_template(
                SYSTEM_PROMPT + "\n\nHandle voice interaction.\n\nUser: {text}\nResponse:"
            )
            chain = prompt | self.llm
            response = await chain.ainvoke({"text": text})
            return response.content

        prompt = ChatPromptTemplate.from_template(
            SYSTEM_PROMPT + "\n\nUser: {text}\nResponse:"
        )
        chain = prompt | self.llm
        response = await chain.ainvoke({"text": text})
        return response.content

    def _fallback_response(self, text: str, intent: IntentClassification, context: dict[str, Any] | None = None) -> str:
        """Return a template response when no LLM provider is available."""
        greeting_keywords = ["hello", "hi", "hey", "greetings", "sup", "yo", "howdy"]
        greeting = any(g in text.lower() for g in greeting_keywords)

        if greeting:
            return "Hello! I'm Jarvis. To unlock my full intelligence, please add an API key in Settings. Without one, I can still acknowledge you — but I need a provider to think and respond properly."

        if text.lower().strip("?") in ("what can you do", "who are you", "help"):
            return (
                "I'm Jarvis — your AI OS assistant. Here's what I can do:\n\n"
                "- **Chat & Answer Questions** (requires API key)\n"
                "- **Multi-step Task Automation** (requires API key)\n"
                "- **Memory & Recall** (requires API key)\n"
                "- **Device Control** (Android integration)\n\n"
                "To enable AI features, go to **Settings** and add your API key. "
                "I support OpenAI, Anthropic, Google Gemini, Groq, and more."
            )

        return (
            "I received your message. To generate a response, I need an AI provider configured.\n\n"
            "**Please go to Settings → API Key and add your key.**\n\n"
            "I support: **OpenAI**, **Anthropic (Claude)**, **Google Gemini**, "
            "**Groq**, **Mistral**, **OpenRouter**, and **DeepSeek**."
        )
