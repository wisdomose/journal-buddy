import { Body, Controller, Get, HttpCode, Inject, Param, Post } from "@nestjs/common";
import {
  ApiAcceptedResponse,
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiTags,
  ApiUnauthorizedResponse,
} from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { ProblemDto } from "../common/problem.dto.js";
import { UUID } from "../common/validation.js";
import { CreateImportDto, ImportDto, ImportUploadDto } from "./imports.dto.js";
import { importDto, ImportsService } from "./imports.service.js";

@ApiTags("imports")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("imports")
export class ImportsController {
  constructor(@Inject(ImportsService) private readonly service: ImportsService) {}

  /** A new import and a presigned PUT for its CSV (10 minutes). Then upload the file and start it. */
  @Post()
  @ApiCreatedResponse({ type: ImportUploadDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  create(@Session() session: UserSession, @Body() body: CreateImportDto): Promise<ImportUploadDto> {
    return this.service.create(session.user.id, body);
  }

  /** Queues the uploaded file. Poll GET /imports/{id} until it has succeeded or failed. */
  @Post(":id/start")
  @HttpCode(202)
  @ApiAcceptedResponse({ type: ImportDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiConflictResponse({ type: ProblemDto, description: "The file isn't uploaded, or not at the size given" })
  start(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<ImportDto> {
    return this.service.start(session.user.id, id);
  }

  /** Deletes the trades the import made and frees their ids, so the file can be imported again. */
  @Post(":id/undo")
  @HttpCode(200)
  @ApiOkResponse({ type: ImportDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiConflictResponse({ type: ProblemDto, description: "The import hasn't finished" })
  undo(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<ImportDto> {
    return this.service.undo(session.user.id, id);
  }

  /** Status, counts and the rows that could not be imported. */
  @Get(":id")
  @ApiOkResponse({ type: ImportDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  async get(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<ImportDto> {
    return importDto(await this.service.row(session.user.id, id));
  }
}
